package pumpup.core.agent.advisors;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.toolsearch.ToolSearchRequest;
import org.springframework.ai.tool.toolsearch.ToolSearchResponse;

import pumpup.core.agent.advisors.McpToolSearchAdvisor.NameWordsToolIndex;

import static org.junit.jupiter.api.Assertions.*;

/// The tool index splits and stems names and queries alike, so a camelCase name, a tool name, or a word in
/// another form finds its tool.
class NameWordsToolIndexTest {

  private static final String SESSION = "s";

  /// A camelCase query finds its tool first: the query is split like the names.
  @Test
  void camelCaseQueryFindsItsTool() {
    var index = mkIndex();

    assertEquals("plain_getThreads", searchTop(index, "getThreads"));
    assertEquals("plain_getThreadDetails", searchTop(index, "plain_getThreadDetails"));
  }

  /// A singular finds a plural name, and a plural a singular one.
  @Test
  void stemmedQueryFindsOtherForms() {
    var index = mkIndex();

    assertTrue(searchNames(index, "thread").contains("plain_getThreads"));
    assertEquals("linear_create_issue", searchTop(index, "issues"));
  }

  /// A word joined by `_` in a description is split like the query.
  @Test
  void descriptionIdentifierFindsItsTool() {
    var index = mkIndex();

    assertEquals("linear_update", searchTop(index, "issue_id"));
  }

  /// An exact tool name ranks first, above a longer name that holds it.
  @Test
  void exactNameRanksFirst() {
    var index = mkIndex();

    assertEquals("linear_create_issue", searchTop(index, "linear_create_issue"));
  }

  /// An index over a few Plain and Linear tools, as the advisor fills it.
  private static NameWordsToolIndex mkIndex() {
    var index = new NameWordsToolIndex();
    index.add(SESSION, "1", "plain_getThreads", "List threads in the workspace.");
    index.add(SESSION, "2", "plain_getThreadDetails", "Get one thread with its timeline.");
    index.add(SESSION, "3", "plain_markThreadAsTodo", "Mark a thread as todo.");
    index.add(SESSION, "4", "plain_tier", "Get a tier.");
    index.add(SESSION, "5", "linear_create_issue", "Create an issue in a team.");
    index.add(SESSION, "6", "linear_create_issue_comment", "Comment.");
    index.add(SESSION, "7", "linear_update", "Update by issue_id.");
    return index;
  }

  /// The first tool a query finds.
  private static String searchTop(NameWordsToolIndex index, String query) {
    return searchNames(index, query).getFirst();
  }

  /// The tools a query finds, best first.
  private static List<String> searchNames(NameWordsToolIndex index, String query) {
    ToolSearchResponse response = index.search(new ToolSearchRequest(SESSION, query, null, null));
    return response.toolReferences().stream().map(r -> r.toolName()).toList();
  }
}
