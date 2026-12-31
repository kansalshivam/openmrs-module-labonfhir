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
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Task;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.module.fhir2.api.FhirTaskService;

@RunWith(MockitoJUnitRunner.class)
public class LabCreationListenerStopTaskTest {
	
	@Mock
	private FhirTaskService fhirTaskService;
	
	@Mock
	private IBundleProvider stored;
	
	@InjectMocks
	private LabCreationListener listener = new LabCreationListener() {
		
		@Override
		public void processMessage(Message message) {
		}
	};
	
	@Test
	public void createLabBundle_shouldMarkATaskWithAFocusAsARequestToStopThatOrder() {
		Task task = new Task();
		task.setFocus(new Reference("ServiceRequest/first-order"));
		
		Task sent = sent(task);
		
		assertTrue(sent.getCode().hasCoding("http://hl7.org/fhir/CodeSystem/task-code", "abort"));
		assertEquals("ServiceRequest/first-order", sent.getFocus().getReference());
	}
	
	@Test
	public void createLabBundle_shouldLeaveATaskForNewOrdersWithoutACode() {
		assertFalse(sent(new Task()).hasCode());
	}
	
	/** The Task in the bundle for the LIS, when OpenMRS reads it back */
	private Task sent(Task task) {
		task.setId("task");
		Practitioner lisUser = new Practitioner();
		lisUser.setId("lis-user");
		List<IBaseResource> resources = new ArrayList<>(Arrays.asList(task, lisUser));
		when(stored.getAllResources()).thenReturn(resources);
		when(fhirTaskService.searchForTasks(any())).thenReturn(stored);
		
		return (Task) listener.createLabBundle(task).getEntry().stream().map(Bundle.BundleEntryComponent::getResource)
		        .filter(Task.class::isInstance).findFirst().get();
	}
}
