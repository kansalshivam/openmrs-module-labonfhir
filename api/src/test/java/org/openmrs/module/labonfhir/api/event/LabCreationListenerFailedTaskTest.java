package org.openmrs.module.labonfhir.api.event;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;

import javax.jms.Message;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.rest.api.server.IBundleProvider;
import ca.uhn.fhir.rest.server.exceptions.InternalErrorException;
import org.hl7.fhir.r4.model.Practitioner;
import org.hl7.fhir.r4.model.Task;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.MockitoJUnitRunner;
import org.openmrs.module.fhir2.api.FhirTaskService;
import org.openmrs.module.labonfhir.FhirConfig;
import org.openmrs.module.labonfhir.LabOnFhirConfig;
import org.openmrs.module.labonfhir.api.model.FailedTask;
import org.openmrs.module.labonfhir.api.service.LabOnFhirService;

@RunWith(MockitoJUnitRunner.Silent.class)
public class LabCreationListenerFailedTaskTest {
	
	private static final String TASK_UUID = "9d1a6e0e-6b6e-4c5c-9d3a-0a6a3f1f2b11";
	
	@Mock
	private FhirConfig fhirConfig;
	
	@Mock
	private LabOnFhirConfig config;
	
	@Mock
	private FhirTaskService fhirTaskService;
	
	@Mock
	private LabOnFhirService labOnFhirService;
	
	@Spy
	private FhirContext ctx = FhirContext.forR4();
	
	@InjectMocks
	private LabCreationListener listener = new LabCreationListener() {
		
		@Override
		public void processMessage(Message message) {
		}
	};
	
	private final Task task = new Task();
	
	@Before
	public void setUp() throws Exception {
		task.setId(TASK_UUID);
		Practitioner lisUser = new Practitioner();
		lisUser.setId("lis-user");
		IBundleProvider stored = mock(IBundleProvider.class);
		when(stored.getAllResources()).thenReturn(new ArrayList<>(Collections.singletonList(lisUser)));
		when(fhirTaskService.searchForTasks(any())).thenReturn(stored);
		when(config.getActivateFhirPush()).thenReturn(true);
	}
	
	@Test
	public void sendTask_shouldKeepTheTaskForTheRetryWhenTheErrorIsShort() throws Exception {
		assertKept(new InternalErrorException("HTTP 503 Service Unavailable"), "HTTP 503 Service Unavailable");
	}
	
	@Test
	public void sendTask_shouldKeepTheTaskForTheRetryWhenTheErrorHasNoMessage() throws Exception {
		assertKept(new NullPointerException(), "java.lang.NullPointerException");
	}
	
	@Test
	public void sendTask_shouldCutALongErrorToTheLengthOfTheColumn() throws Exception {
		String longError = String.join("", Collections.nCopies(30, "HTTP 409 : "));
		
		assertKept(new InternalErrorException(longError), longError.substring(0, MAX_ERROR));
	}
	
	private static final int MAX_ERROR = 255;
	
	private void assertKept(Exception error, String expected) throws Exception {
		when(fhirConfig.getFhirClient()).thenThrow(error);
		
		listener.sendTask(task);
		
		ArgumentCaptor<FailedTask> kept = ArgumentCaptor.forClass(FailedTask.class);
		verify(labOnFhirService).saveOrUpdateFailedTask(kept.capture());
		assertEquals(TASK_UUID, kept.getValue().getTaskUuid());
		assertEquals(expected, kept.getValue().getError());
		assertFalse(kept.getValue().getIsSent());
	}
}
