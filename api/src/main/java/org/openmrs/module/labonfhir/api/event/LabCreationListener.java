package org.openmrs.module.labonfhir.api.event;

import javax.jms.Message;
import java.util.HashSet;
import java.util.List;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.model.api.Include;
import ca.uhn.fhir.rest.api.server.IBundleProvider;
import ca.uhn.fhir.rest.param.TokenAndListParam;
import ca.uhn.fhir.rest.param.TokenParam;

import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.Task;
import org.openmrs.api.context.Daemon;
import org.openmrs.event.EventListener;
import org.openmrs.module.DaemonToken;
import org.openmrs.module.fhir2.FhirConstants;
import org.openmrs.module.fhir2.api.FhirLocationService;
import org.openmrs.module.fhir2.api.FhirPractitionerService;
import org.openmrs.module.fhir2.api.FhirTaskService;
import org.openmrs.module.fhir2.api.util.FhirUtils;
import org.openmrs.module.labonfhir.FhirConfig;
import org.openmrs.module.labonfhir.LabOnFhirConfig;
import org.openmrs.module.labonfhir.api.model.FailedTask;
import org.openmrs.module.labonfhir.api.service.LabOnFhirService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.openmrs.module.fhir2.api.search.param.TaskSearchParams;

public abstract class LabCreationListener implements EventListener {
	
	/** The length of the error column of a failed Task */
	private static final int MAX_ERROR_LENGTH = 255;
	
	private static final Logger log = LoggerFactory.getLogger(EncounterCreationListener.class);
	
	private DaemonToken daemonToken;
	
	@Autowired
	@Qualifier("labOrderFhirConfig")
	private FhirConfig fhirConfig;
	
	@Autowired
	private LabOnFhirConfig config;
	
	@Autowired
	@Qualifier("fhirR4")
	private FhirContext ctx;
	
	@Autowired
	FhirLocationService fhirLocationService;
	
	@Autowired
	private FhirTaskService fhirTaskService;
	
	@Autowired
	private LabOnFhirService labOnFhirService;
	
	@Autowired
	private FhirPractitionerService practitionerService;
	
	public DaemonToken getDaemonToken() {
		return daemonToken;
	}
	
	public void setDaemonToken(DaemonToken daemonToken) {
		this.daemonToken = daemonToken;
	}
	
	@Override
	public void onMessage(Message message) {
		log.trace("Received message {}", message);
		
		Daemon.runInDaemonThread(() -> {
			try {
				processMessage(message);
			}
			catch (Exception e) {
				log.error("Failed to update the user's last viewed patients property", e);
			}
		}, daemonToken);
	}
	
	public abstract void processMessage(Message message);
	
	public Bundle createLabBundle(Task task) {
		TokenAndListParam uuid = new TokenAndListParam().addAnd(new TokenParam(task.getIdElement().getIdPart()));
		HashSet<Include> includes = new HashSet<>();
		includes.add(new Include("Task:patient"));
		includes.add(new Include("Task:owner"));
		includes.add(new Include("Task:encounter"));
		includes.add(new Include("Task:based-on"));
		
		IBundleProvider labBundle = fhirTaskService
		        .searchForTasks(new TaskSearchParams(null, null, null, null, null, uuid, null, null, includes));
		
		Bundle transactionBundle = new Bundle();
		transactionBundle.setType(Bundle.BundleType.TRANSACTION);
		List<IBaseResource> labResources = labBundle.getAllResources();
		if (!task.getLocation().isEmpty()) {
			labResources.add(fhirLocationService.get(FhirUtils.referenceToId(task.getLocation().getReference()).get()));
		}
		boolean practtionerIncluded = false;
		for (IBaseResource r : labResources) {
			if (((Resource) r).fhirType().equals(FhirConstants.PRACTITIONER)) {
				practtionerIncluded = true;
			}
		}
		if (!practtionerIncluded) {
			labResources.add(
			    practitionerService.get(FhirUtils.referenceToId(task.getOwner().getReference()).get()).setActive(true));
		}
		
		for (IBaseResource r : labResources) {
			Resource resource = (Resource) r;
			Bundle.BundleEntryComponent component = transactionBundle.addEntry();
			component.setResource(resource);
			component.getRequest().setUrl(resource.fhirType() + "/" + resource.getIdElement().getIdPart())
			        .setMethod(Bundle.HTTPVerb.PUT);
			
		}
		return transactionBundle;
	}
	
	protected void sendTask(Task task) {
		if (task != null) {
			if (config.getActivateFhirPush()) {
				Bundle labBundle = createLabBundle(task);
				try {
					fhirConfig.getFhirClient().transaction().withBundle(labBundle).execute();
				}
				catch (Exception e) {
					log.error("Failed to send Task with UUID {}", task.getIdElement().getIdPart(), e);
					saveFailedTask(task.getIdElement().getIdPart(), reasonOf(e));
				}
				log.debug(ctx.newJsonParser().setPrettyPrint(true).encodeResourceToString(labBundle));
			}
		}
	}
	
	/**
	 * Why a Task could not be sent, short enough for the column it is stored in. It must not fail: a
	 * Task that isn't saved here is never sent again.
	 */
	private static String reasonOf(Exception e) {
		Throwable reason = e.getCause() != null ? e.getCause() : e;
		String message = reason.getMessage() != null ? reason.getMessage() : reason.getClass().getName();
		return message.substring(0, Math.min(message.length(), MAX_ERROR_LENGTH));
	}
	
	private void saveFailedTask(String taskUuid, String error) {
		FailedTask failedTask = new FailedTask();
		failedTask.setError(error);
		failedTask.setIsSent(false);
		failedTask.setTaskUuid(taskUuid);
		labOnFhirService.saveOrUpdateFailedTask(failedTask);
	}
}
