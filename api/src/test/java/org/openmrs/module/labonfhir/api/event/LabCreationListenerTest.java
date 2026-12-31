package org.openmrs.module.labonfhir.api.event;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.jms.Message;

import ca.uhn.fhir.rest.api.server.IBundleProvider;
import ca.uhn.fhir.rest.server.exceptions.ResourceNotFoundException;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.ServiceRequest;
import org.hl7.fhir.r4.model.Task;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.module.fhir2.api.FhirPractitionerService;
import org.openmrs.module.fhir2.api.FhirTaskService;

@RunWith(MockitoJUnitRunner.class)
public class LabCreationListenerTest {
	
	private static final String CLINICIAN_UUID = "c2299800-cca9-11e0-9572-0800200c9a66";
	
	private static final String CLINICIAN = "Practitioner/" + CLINICIAN_UUID;
	
	@Mock
	private FhirTaskService fhirTaskService;
	
	@Mock
	private FhirPractitionerService practitionerService;
	
	@Mock
	private IBundleProvider stored;
	
	@InjectMocks
	private LabCreationListener listener = new LabCreationListener() {
		
		@Override
		public void processMessage(Message message) {
		}
	};
	
	@Test
	public void createLabBundle_shouldNameTheClinicianOfTheOrderAsRequesterOfTheTask() {
		when(practitionerService.get(CLINICIAN_UUID)).thenReturn(new Practitioner());
		ServiceRequest order = order();
		order.setRequester(new Reference(CLINICIAN));
		
		assertEquals(CLINICIAN, sentTask(order).getRequester().getReference());
	}
	
	@Test
	public void createLabBundle_shouldLeaveTheRequesterOutWhenTheOrderHasNone() {
		assertFalse(sentTask(order()).hasRequester());
	}
	
	@Test
	public void createLabBundle_shouldSendTheRecordOfTheClinician() {
		Practitioner clinician = new Practitioner();
		clinician.setId(CLINICIAN);
		clinician.addName().setFamily("Clinician");
		when(practitionerService.get(CLINICIAN_UUID)).thenReturn(clinician);
		ServiceRequest order = order();
		order.setRequester(new Reference(CLINICIAN));
		
		Bundle bundle = bundle(order);
		
		assertTrue(bundle.getEntry().stream().anyMatch(entry -> entry.getResource() == clinician
		        && CLINICIAN.equals(entry.getRequest().getUrl())));
	}
	
	@Test
	public void createLabBundle_shouldSendTheOrderWhenTheClinicianCannotBeRead() {
		when(practitionerService.get(CLINICIAN_UUID)).thenThrow(new ResourceNotFoundException("not here"));
		ServiceRequest order = order();
		order.setRequester(new Reference(CLINICIAN));
		
		assertTrue(bundle(order).getEntry().stream().anyMatch(entry -> entry.getResource() == order));
	}
	
	private static ServiceRequest order() {
		ServiceRequest order = new ServiceRequest();
		order.setId("order");
		return order;
	}
	
	/** The Task in the bundle for the LIS, when OpenMRS reads the Task back with this order */
	private Task sentTask(ServiceRequest order) {
		return (Task) bundle(order).getEntry().stream().map(Bundle.BundleEntryComponent::getResource)
		        .filter(Task.class::isInstance).findFirst().get();
	}
	
	private Bundle bundle(ServiceRequest order) {
		Task task = new Task();
		task.setId("task");
		Practitioner lisUser = new Practitioner();
		lisUser.setId("lis-user");
		List<IBaseResource> resources = new ArrayList<>(Arrays.asList(order, task, lisUser));
		when(stored.getAllResources()).thenReturn(resources);
		when(fhirTaskService.searchForTasks(any())).thenReturn(stored);
		
		return listener.createLabBundle(task);
	}
}
