package org.openmrs.module.labonfhir.api;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.hl7.fhir.r4.model.BooleanType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.DecimalType;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Quantity;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.StringType;
import org.hl7.fhir.r4.model.Task;
import org.openmrs.Encounter;
import org.openmrs.EncounterProvider;
import org.openmrs.Obs;
import org.openmrs.Order;
import org.openmrs.Patient;
import org.openmrs.PersonAttribute;
import org.openmrs.TestOrder;
import org.openmrs.api.db.DAOException;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.FhirObservationService;
import org.openmrs.module.fhir2.api.FhirPractitionerService;
import org.openmrs.module.fhir2.api.FhirTaskService;
import org.openmrs.module.labonfhir.LabOnFhirConfig;
import org.openmrs.module.labonfhir.api.fhir.OrderCreationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ca.uhn.fhir.context.FhirContext;

@Component
public class LabOrderHandler {
	
	private static final Logger log = LoggerFactory.getLogger(LabOrderHandler.class);
	
	@Autowired
	private LabOnFhirConfig config;
	
	@Autowired
	private FhirTaskService taskService;
	
	@Autowired
	private FhirObservationService observationService;
	
	@Autowired
	private FhirPractitionerService practitionerService;
	
	@Autowired
	@Qualifier("fhirR4")
	private FhirContext fhirContext;
	
	public Task createOrder(Order order) throws OrderCreationException {
		PersonAttribute demoAttr = order.getPatient().getAttribute(LabOnFhirConfig.DEMO_PATIENT_ATTR);
		if (config.filterDemoData() && Boolean.valueOf(demoAttr != null ? demoAttr.getValue() : "false")) {
			log.info("Skiping Demo Order : " + order.getUuid() + " for Patient " + order.getPatient().getUuid());
			return null;
		}
		
		//TDO: MAKE THIS A GLOBAL CONFIG
		final String REQUIRED_TESTS_UUIDS = config.getOrderTestUuids(); // GeneXpert
		// Exit if Test Order doesn't contain required tests
		boolean mappedTestsExist = false;
		for (Obs obs : order.getEncounter().getObs()) {
			if (Arrays.stream(REQUIRED_TESTS_UUIDS.split(",")).anyMatch(s -> s.equals(obs.getConcept().getUuid())
			        || (obs.getValueCoded() != null && s.equals(obs.getValueCoded().getUuid())))) {
				mappedTestsExist = true;
			}
		}
		
		if (!mappedTestsExist && config.filterOrderByTestUuuids()) {
			return null;
		}
		
		if (isStopOrder(order)) {
			return createStopRequest(order);
		}
		
		List<Task.ParameterComponent> taskInputs = null;
		if (config.addObsAsTaskInput()) {
			taskInputs = new ArrayList<>();
			for (Obs obs : order.getEncounter().getObs()) {
				Observation observation = observationService.get(obs.getUuid());
				Task.ParameterComponent input = new Task.ParameterComponent();
				input.setType(observation.getCode());
				//this is a temporaly fix because currentl the TASK api supports ony few value types
				//TO DO The OpenMRS task api should support more value types ie ValueQuantity ,valueCodeableConcept , valueboolean
				if (observation.getValue() instanceof CodeableConcept) {
					CodeableConcept concept = (CodeableConcept) observation.getValue();
					input.setValue(new StringType().setValue(concept.getCodingFirstRep().getDisplay()));
				} else if (observation.getValue() instanceof Quantity) {
					Double quantity = ((Quantity) observation.getValue()).getValue().doubleValue();
					DecimalType decimal = new DecimalType();
					decimal.setValue(quantity);
					input.setValue(decimal);
				} else if (observation.getValue() instanceof BooleanType) {
					input.setValue(new StringType().setValue(((BooleanType) observation.getValue()).getValueAsString()));
				} else {
					input.setValue(observation.getValue());
				}
				taskInputs.add(input);
			}
		}
		// Create References
		List<Reference> basedOnRefs = Collections
		        .singletonList(newReference(order.getUuid(), FhirConstants.SERVICE_REQUEST));
		
		Reference forReference = newReference(order.getPatient().getUuid(), FhirConstants.PATIENT);
		
		Reference ownerRef = newReference(config.getLisUserUuid(), FhirConstants.PRACTITIONER);
		
		Reference encounterRef = newReference(order.getEncounter().getUuid(), FhirConstants.ENCOUNTER);
		
		Optional<EncounterProvider> requesterProvider = order.getEncounter().getActiveEncounterProviders().stream()
		        .findFirst();
		
		Reference requesterRef = requesterProvider.isPresent()
		        ? newReference(requesterProvider.get().getProvider().getUuid(), FhirConstants.PRACTITIONER)
		        : null;
		
		try {
			practitionerService.get(config.getLisUserUuid());
		}
		catch (Exception e) {
			if (requesterRef != null) {
				ownerRef = requesterRef;
			} else {
				ownerRef = newReference(order.getEncounter().getCreator().getUuid(), FhirConstants.PRACTITIONER);
			}
			
		}
		
		Reference locationRef = null;
		if (order.getEncounter().getLocation() != null) {
			locationRef = newReference(order.getEncounter().getLocation().getUuid(), FhirConstants.LOCATION);
		}
		
		// Create Task Resource for given Order
		Task newTask = createTask(basedOnRefs, forReference, ownerRef, encounterRef, locationRef, taskInputs);
		
		if (order.getEncounter().getActiveEncounterProviders().isEmpty()) {
			newTask.setRequester(requesterRef);
		}
		
		// Save the new Task Resource
		try {
			newTask = taskService.create(newTask);
		}
		catch (DAOException e) {
			throw new OrderCreationException("Exception occurred while creating task for order " + order.getId());
		}
		return newTask;
	}
	
	private Task createTask(List<Reference> basedOnRefs, Reference forReference, Reference ownerRef, Reference encounterRef,
	        Reference locationRef, List<Task.ParameterComponent> taskInputs) {
		Task newTask = new Task();
		newTask.setStatus(Task.TaskStatus.REQUESTED);
		newTask.setIntent(Task.TaskIntent.ORDER);
		newTask.setBasedOn(basedOnRefs);
		newTask.setFor(forReference);
		newTask.setOwner(ownerRef);
		newTask.setEncounter(encounterRef);
		newTask.setLocation(locationRef);
		if (taskInputs != null) {
			newTask.setInput(taskInputs);
		}
		return newTask;
	}
	
	/**
	 * Creates the Tasks for an encounter: one for the orders it places, and one for each lab order it
	 * stops.
	 */
	public List<Task> createTasks(Encounter encounter) throws OrderCreationException {
		List<Task> tasks = new ArrayList<>();
		Task newOrders = createOrder(encounter);
		if (newOrders != null) {
			tasks.add(newOrders);
		}
		if (!isFilteredDemoPatient(encounter.getPatient())) {
			for (Order order : encounter.getOrders()) {
				if (order instanceof TestOrder && isStopOrder(order)) {
					tasks.add(createStopRequest(order));
				}
			}
		}
		return tasks;
	}
	
	private boolean isFilteredDemoPatient(Patient patient) {
		PersonAttribute demoAttr = patient.getAttribute(LabOnFhirConfig.DEMO_PATIENT_ATTR);
		return config.filterDemoData() && Boolean.valueOf(demoAttr != null ? demoAttr.getValue() : "false");
	}
	
	private static boolean isStopOrder(Order order) {
		return order.getAction() == Order.Action.DISCONTINUE && order.getPreviousOrder() != null;
	}
	
	/**
	 * Creates the Task that asks the lab to stop an order: its focus is the order to stop. The Task is
	 * based on the discontinue order, so that the lab's answer goes to that order.
	 */
	private Task createStopRequest(Order stopOrder) throws OrderCreationException {
		Encounter encounter = stopOrder.getEncounter();
		Reference requesterRef = encounter.getActiveEncounterProviders().stream().findFirst()
		        .map(provider -> newReference(provider.getProvider().getUuid(), FhirConstants.PRACTITIONER)).orElse(null);
		Reference ownerRef = newReference(config.getLisUserUuid(), FhirConstants.PRACTITIONER);
		try {
			practitionerService.get(config.getLisUserUuid());
		}
		catch (Exception e) {
			ownerRef = requesterRef != null ? requesterRef
			        : newReference(encounter.getCreator().getUuid(), FhirConstants.PRACTITIONER);
		}
		Reference locationRef = encounter.getLocation() == null ? null
		        : newReference(encounter.getLocation().getUuid(), FhirConstants.LOCATION);
		
		Task task = createTask(
		    Collections.singletonList(newReference(stopOrder.getUuid(), FhirConstants.SERVICE_REQUEST)),
		    newReference(stopOrder.getPatient().getUuid(), FhirConstants.PATIENT), ownerRef,
		    newReference(encounter.getUuid(), FhirConstants.ENCOUNTER), locationRef, null);
		task.setFocus(newReference(stopOrder.getPreviousOrder().getUuid(), FhirConstants.SERVICE_REQUEST));
		try {
			return taskService.create(task);
		}
		catch (DAOException e) {
			throw new OrderCreationException("Exception occurred while creating task to stop order " + stopOrder.getId());
		}
	}
	
	public Task createOrder(Encounter encounter) throws OrderCreationException {
		List<Order> newOrders = encounter.getOrders().stream().filter(order -> !isStopOrder(order))
		        .collect(Collectors.toList());
		if (newOrders.isEmpty()) {
			return null;
		}
		PersonAttribute demoAttr = encounter.getPatient().getAttribute(LabOnFhirConfig.DEMO_PATIENT_ATTR);
		if (config.filterDemoData() && Boolean.valueOf(demoAttr != null ? demoAttr.getValue() : "false")) {
			log.info("Skiping Demo Encounter : " + encounter.getUuid() + " for Patient " + encounter.getPatient().getUuid());
			return null;
		}
		// Create References
		List<Reference> basedOnRefs = newOrders.stream().map(order -> {
			AtomicReference<Order> orders = new AtomicReference<>();
			orders.set(order);
			
			if (orders.get() != null) {
				return newReference(orders.get().getUuid(), FhirConstants.SERVICE_REQUEST);
			} else {
				return null;
			}
		}).collect(Collectors.toList());
		
		Reference forReference = newReference(encounter.getPatient().getUuid(), FhirConstants.PATIENT);
		
		Reference ownerRef = newReference(config.getLisUserUuid(), FhirConstants.PRACTITIONER);
		
		Reference encounterRef = newReference(encounter.getUuid(), FhirConstants.ENCOUNTER);
		
		Reference locationRef = newReference(encounter.getLocation().getUuid(), FhirConstants.LOCATION);
		
		Optional<EncounterProvider> requesterProvider = encounter.getActiveEncounterProviders().stream().findFirst();
		
		Reference requesterRef = requesterProvider.isPresent()
		        ? newReference(requesterProvider.get().getProvider().getUuid(), FhirConstants.PRACTITIONER)
		        : null;
		try {
			practitionerService.get(config.getLisUserUuid());
		}
		catch (Exception e) {
			if (requesterRef != null) {
				ownerRef = requesterRef;
			} else {
				ownerRef = newReference(encounter.getCreator().getUuid(), FhirConstants.PRACTITIONER);
			}
		}
		
		List<Task.ParameterComponent> taskInputs = null;
		if (config.addObsAsTaskInput()) {
			taskInputs = new ArrayList<>();
			for (Obs obs : encounter.getObs()) {
				Observation observation = observationService.get(obs.getUuid());
				Task.ParameterComponent input = new Task.ParameterComponent();
				input.setType(observation.getCode());
				input.setValue(observation.getValue());
				taskInputs.add(input);
			}
		}
		
		// Create Task Resource for given Order
		Task newTask = createTask(basedOnRefs, forReference, ownerRef, encounterRef, locationRef, taskInputs);
		
		if (!encounter.getActiveEncounterProviders().isEmpty()) {
			newTask.setRequester(requesterRef);
		}
		
		// Save the new Task Resource
		try {
			newTask = taskService.create(newTask);
			log.debug(
			    "Fhir Task Created " + fhirContext.newJsonParser().setPrettyPrint(true).encodeResourceToString(newTask));
		}
		catch (DAOException e) {
			throw new OrderCreationException("Exception occurred while creating task for encounter " + encounter.getId());
		}
		return newTask;
	}
	
	private Reference newReference(String uuid, String type) {
		return new Reference().setReference(type + "/" + uuid).setType(type);
	}
	
}
