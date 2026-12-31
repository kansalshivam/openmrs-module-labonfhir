package org.openmrs.module.labonfhir.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.List;

import ca.uhn.fhir.context.FhirContext;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.Task;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.DrugOrder;
import org.openmrs.Encounter;
import org.openmrs.Location;
import org.openmrs.Order;
import org.openmrs.Patient;
import org.openmrs.TestOrder;
import org.openmrs.User;
import org.openmrs.module.fhir2.api.FhirObservationService;
import org.openmrs.module.fhir2.api.FhirPractitionerService;
import org.openmrs.module.fhir2.api.FhirTaskService;
import org.openmrs.module.labonfhir.LabOnFhirConfig;

@RunWith(MockitoJUnitRunner.Silent.class)
public class LabOrderHandlerStopOrderTest {
	
	private static final String LIS_USER_UUID = "5b2f1b0e-3a0c-4a51-9d6a-0a1f6f2c9c11";
	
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
	
	private Encounter encounter;
	
	@Before
	public void setUp() {
		when(config.getOrderTestUuids()).thenReturn("");
		when(config.getLisUserUuid()).thenReturn(LIS_USER_UUID);
		when(practitionerService.get(LIS_USER_UUID)).thenReturn(new Practitioner());
		when(taskService.create(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));
		encounter = new Encounter();
		encounter.setPatient(new Patient());
		encounter.setLocation(new Location());
		encounter.setCreator(new User());
		encounter.setObs(new HashSet<>());
	}
	
	@Test
	public void createOrder_shouldAskTheLabToStopTheFirstOrder() throws Exception {
		Order stop = stopped(new TestOrder());
		
		assertStops(handler.createOrder(stop), stop);
	}
	
	@Test
	public void createTasks_shouldAskTheLabToStopTheFirstOrder() throws Exception {
		Order stop = stopped(new TestOrder());
		
		List<Task> tasks = handler.createTasks(encounter);
		
		assertEquals(1, tasks.size());
		assertStops(tasks.get(0), stop);
	}
	
	@Test
	public void createTasks_shouldKeepNewOrdersApartFromTheOnesToStop() throws Exception {
		Order newOrder = placed(new TestOrder());
		Order stop = stopped(new TestOrder());
		
		List<Task> tasks = handler.createTasks(encounter);
		
		assertEquals(2, tasks.size());
		assertFalse(tasks.get(0).hasFocus());
		assertEquals(1, tasks.get(0).getBasedOn().size());
		assertEquals("ServiceRequest/" + newOrder.getUuid(), tasks.get(0).getBasedOnFirstRep().getReference());
		assertStops(tasks.get(1), stop);
	}
	
	@Test
	public void createTasks_shouldNotTellTheLabAboutAStoppedDrugOrder() throws Exception {
		stopped(new DrugOrder());
		
		assertTrue(handler.createTasks(encounter).isEmpty());
	}
	
	private static void assertStops(Task task, Order stop) {
		assertEquals("ServiceRequest/" + stop.getPreviousOrder().getUuid(), task.getFocus().getReference());
		assertEquals(1, task.getBasedOn().size());
		assertEquals("ServiceRequest/" + stop.getUuid(), task.getBasedOnFirstRep().getReference());
		assertEquals(Task.TaskStatus.REQUESTED, task.getStatus());
	}
	
	private Order placed(Order order) {
		order.setPatient(encounter.getPatient());
		order.setEncounter(encounter);
		encounter.addOrder(order);
		return order;
	}
	
	private Order stopped(Order first) {
		first.setPatient(encounter.getPatient());
		return placed(first.cloneForDiscontinuing());
	}
}
