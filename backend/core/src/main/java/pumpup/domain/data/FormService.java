package pumpup.domain.data;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import pumpup.domain.run.RunTypes.Field;
import pumpup.external.AppEvents;
import pumpup.external.AppEvents.ProjectChanged;
import pumpup.external.AnalyticsService;

/// Data-ops for the form aggregate: create, replace and delete a project's forms. Callers check the project scope.
@Service
@RequiredArgsConstructor
public class FormService {

  private final FormRepository formRepository;
  private final ApplicationEventPublisher publisher;
  private final AnalyticsService analytics;

  /// Create a form on the project that starts runs of `agentId`, an agent of that project.
  public Form createForm(ObjectId projectId, ObjectId agentId, String name, String description, List<Field> fields) {
    var form = Form.create(projectId, agentId, name.trim(), description, fields);
    var inserted = formRepository.insert(form);
    publishChanged(inserted);
    capture("project:form_create", inserted);
    return inserted;
  }

  /// Replace a form's agent, name, description and fields; `agentId` is an agent of the form's project.
  public Form updateForm(ObjectId formId, ObjectId agentId, String name, String description, List<Field> fields) {
    var updated = formRepository.updateById(formId,
        form -> form.withAgentId(agentId).withName(name.trim()).withDescription(description).withFields(fields));
    publishChanged(updated);
    capture("project:form_update", updated);
    return updated;
  }

  /// Turn the form's public link on with a new token, or off; the old link stops working either way.
  public Form setPublic(ObjectId formId, boolean on) {
    var token = on ? UUID.randomUUID() : null;
    var updated = formRepository.updateById(formId, form -> form.withPublicToken(token));
    publishChanged(updated);
    capture(on ? "project:form_public" : "project:form_private", updated);
    return updated;
  }

  /// Delete a form; the runs it started keep its id in their origin.
  public void deleteForm(ObjectId formId) {
    var form = formRepository.findByIdThrow(formId);
    formRepository.delete(form);
    publishChanged(form);
    capture("project:form_delete", form);
  }

  /// Delete every form of the deleted agent, in the agent-delete transaction.
  @EventListener
  public void onAgentDeleted(AppEvents.AgentDeleted e) {
    formRepository.deleteByAgentId(e.agent().id());
  }

  /// Tell live tabs the form's project moved.
  private void publishChanged(Form form) {
    publisher.publishEvent(new ProjectChanged(form.projectId()));
  }

  /// An analytics `project:` event on the form, under the request user.
  private void capture(String event, Form form) {
    analytics.capture(event, Map.of("project_id", form.projectId().toString(), "form_id", form.id().toString()));
  }
}
