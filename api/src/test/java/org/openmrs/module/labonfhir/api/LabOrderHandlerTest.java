package org.openmrs.module.labonfhir.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.HashSet;

import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.Task;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.Encounter;
import org.openmrs.EncounterProvider;
import org.openmrs.Location;
import org.openmrs.Patient;
import org.openmrs.Provider;
import org.openmrs.TestOrder;
import org.openmrs.module.fhir2.api.FhirObservationService;
import org.openmrs.module.fhir2.api.FhirPractitionerService;
import org.openmrs.module.fhir2.api.FhirTaskService;
import org.openmrs.module.labonfhir.LabOnFhirConfig;

import ca.uhn.fhir.context.FhirContext;

@RunWith(MockitoJUnitRunner.Silent.class)
public class LabOrderHandlerTest {
	
	private static final String LIS_USER_UUID = "5b2f1b0e-3a0c-4a51-9d6a-0a1f6f2c9c11";
	
	private static final String CLINICIAN_UUID = "c2299800-cca9-11e0-9572-0800200c9a66";
	
	@Mock
	private LabOnFhirConfig config;
	
	@Mock
	private FhirTaskService taskService;
	
	@Mock
	private FhirObservationService observationService;
	
	@Mock
	private FhirPractitionerService practitionerService;
	
	@Spy
	private FhirContext fhirContext = FhirContext.forR4();
	
	@InjectMocks
	private LabOrderHandler handler;
	
	@Before
	public void setUp() {
		when(config.getOrderTestUuids()).thenReturn("");
		when(config.getLisUserUuid()).thenReturn(LIS_USER_UUID);
		when(practitionerService.get(LIS_USER_UUID)).thenReturn(new Practitioner());
		when(taskService.create(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));
	}
	
	@Test
	public void createOrder_shouldNameTheClinicianAsRequesterForAnOrder() throws Exception {
		Task task = handler.createOrder(orderBy(CLINICIAN_UUID));
		
		assertEquals("Practitioner/" + CLINICIAN_UUID, task.getRequester().getReference());
		assertEquals("Practitioner/" + LIS_USER_UUID, task.getOwner().getReference());
	}
	
	@Test
	public void createOrder_shouldNameTheClinicianAsRequesterForAnEncounter() throws Exception {
		Task task = handler.createOrder(orderBy(CLINICIAN_UUID).getEncounter());
		
		assertEquals("Practitioner/" + CLINICIAN_UUID, task.getRequester().getReference());
	}
	
	@Test
	public void createOrder_shouldLeaveTheRequesterOutWhenTheEncounterHasNoProvider() throws Exception {
		assertFalse(handler.createOrder(orderBy(null)).hasRequester());
	}
	
	private static TestOrder orderBy(String providerUuid) {
		Encounter encounter = new Encounter();
		encounter.setPatient(new Patient());
		encounter.setLocation(new Location());
		encounter.setObs(new HashSet<>());
		if (providerUuid != null) {
			Provider provider = new Provider();
			provider.setUuid(providerUuid);
			EncounterProvider encounterProvider = new EncounterProvider();
			encounterProvider.setProvider(provider);
			encounterProvider.setEncounter(encounter);
			encounter.getEncounterProviders().add(encounterProvider);
		}
		TestOrder order = new TestOrder();
		order.setPatient(encounter.getPatient());
		order.setEncounter(encounter);
		encounter.addOrder(order);
		return order;
	}
}
