package pumpup.core.agent.tools;

import pumpup.domain.data.TableService;

/// The `@Tool` / `@ToolParam` text for [RunAgentTools] (the assistant shares the find-rows params) and the tool-limit
/// breach lines, kept out of the code to read as prose. Constant expressions only: annotation values must be constant.
public final class AgentPrompts {

  private AgentPrompts() {
  }

  // tool-limit breach, appended to Spring AI's text by ToolLimitAdvisor
  public static final String LIMIT_TOTAL = """
      Reply now with a short status of what is left; the run continues in a new turn with a fresh budget.""";
  public static final String LIMIT_PER_TOOL = """
      Other tools still work; if you were repeating the same call, try a different approach. \
      Work left over continues in a new turn with a fresh budget. In that turn, keep working until the work is done \
      or a call is refused: never stop early to stay under the limit.""";

  // shared params
  static final String TRANSITIONS_TO = "Step id to move the run into; must be a declared exit of the current step";
  static final String ATTACHMENTS = """
      Paths of run files to show the reviewer, relative to the workspace or absolute: input/<name>, working/<name> \
      or output/<name>. \
      Attach a file you made first with attachFiles (area WORKING). The reviewer sees them in the order you list them.""";
  static final String KEY_VALUE_CONTEXT = "Context shown to the reviewer, as key->value strings";

  // ReadUrl
  static final String READ_URL = """
      Fetch a text file at a public https URL and return its exact text, an HTML page as Markdown, cut at 20,000 \
      characters. For pages and files whose exact text matters: docs pages, API references, markdown, llms.txt. \
      For docs and other text that changes rarely: a result can be up to 6 hours old. For live data, use another \
      tool. \
      For a large API, read the docs page of each endpoint you need, not the whole spec. Use WebFetch when a short \
      answer about a long page is enough.""";
  static final String READ_URL_URL = "A public https URL";

  // Jq
  static final String JQ = """
      Run a jq filter against a JSON file in the workspace (such as results/*.json or input/*.json) without starting \
      Bash. Returns the result inline cut at 20,000 characters, or writes the full result to outputPath.""";
  static final String JQ_FILE_PATH = "Path to the JSON file, relative to the workspace or absolute under it";
  static final String JQ_QUERY = "jq 1.7 filter expression (for example '.items[] | {id, name}')";
  static final String JQ_RAW = "If true, output string results without JSON quotes (like jq -r); default false";
  static final String JQ_OUTPUT_PATH = """
      Optional workspace scratch path to write the full result to instead of returning it inline; cannot be in a \
      read-only directory""";

  // listRunEvents
  static final String LIST_RUN_EVENTS = """
      List this run's events oldest-first. Pass afterEventId to page forward; omit to start from the beginning. \
      Call it only when your turn message says the event history is incomplete, with the afterEventId it gives.""";
  static final String LIST_RUN_EVENTS_AFTER_EVENT_ID = "Return events after this event id (24-char hex)";
  static final String LIST_RUN_EVENTS_LIMIT = "Page size 1-100, default 50";

  // recordAction
  static final String RECORD_ACTION = """
      Record work you did on the run's timeline. \
      Optionally patch the run's working data, tick checklist items, and transition the run along a declared exit. \
      terminal=true in the result means the run is closed; wrap up your reply.""";
  static final String RECORD_ACTION_DESCRIPTION = "What you did";
  static final String RECORD_ACTION_DATA_SET = "Working data fields to set (overwrites existing values)";
  static final String RECORD_ACTION_DATA_SET_ONCE = "Working data fields to set only where no value exists yet";
  static final String RECORD_ACTION_DATA_UNSET = "Working data field paths to remove";
  static final String RECORD_ACTION_CHECKLIST_TICKS = """
      Checklist items to tick, each (stepId, index) into the run's checklist""";

  // publishOutput
  static final String PUBLISH_OUTPUT = """
      Set or change the run's output text and data, or remove output files. What you do not pass stays as it is. \
      Publish files with attachFiles.""";
  static final String PUBLISH_OUTPUT_DESCRIPTION = "What you published or changed, in a few words, for the timeline";
  static final String PUBLISH_OUTPUT_TEXT = """
      The output text (Markdown). Replaces the whole text; an empty string clears it""";
  static final String PUBLISH_OUTPUT_DATA_SET = "Output data fields to set (overwrites existing values)";
  static final String PUBLISH_OUTPUT_DATA_SET_ONCE = "Output data fields to set only where no value exists yet";
  static final String PUBLISH_OUTPUT_DATA_UNSET = "Output data field paths to remove";
  static final String PUBLISH_OUTPUT_REMOVE_FILES = "Names of output files to remove from the run";

  // updateScratchPad
  static final String UPDATE_SCRATCH_PAD = """
      Change the project's scratch pad, shared by every agent and run of this project, in one atomic write. \
      Each operation names top-level keys; a key goes in one operation only. \
      Keys use only letters, digits and _ (scout_last_scan_at, not scout:last_scan_at). \
      Returns { applied, scratchPad }: applied=false means a setOnce key is already held and nothing changed. \
      A write that could take the pad over 4 KB is refused.""";
  static final String UPDATE_SCRATCH_PAD_SET = "Keys to set; overwrites existing values";
  static final String UPDATE_SCRATCH_PAD_SET_ONCE = """
      Keys to set only if every one is absent; if any is held, nothing in this call applies. \
      For locks, with your run id as the value""";
  static final String UPDATE_SCRATCH_PAD_UNSET = "Keys to remove";
  static final String UPDATE_SCRATCH_PAD_INC = """
      Keys to increase by a number (negative to decrease); an absent key starts at 0""";
  static final String UPDATE_SCRATCH_PAD_APPEND = """
      Keys whose list gets these values at the end; a single value is one item; an absent key starts as an empty \
      list""";
  static final String UPDATE_SCRATCH_PAD_ADD_TO_SET = "Like append, but adds only values the list does not have yet";

  // tables: insertRow, upsertRow, updateRow, deleteRow, findRows, aggregateRows
  static final String TABLE = "The table's name, as listed under Tables in this project";
  static final String ROW_DATA = """
      The row as a JSON object of fields. It must hold the table's key field as non-blank text (write a number \
      as "123"). At most 8 KB""";
  static final String ROW_KEY = "The row's key: the value of the table's key field, as text";
  static final String INSERT_ROW = """
      Add a row to one of the project's tables. A row with the same key is refused: use upsertRow to replace it, \
      or updateRow to change its fields. Returns the row's data.""";
  static final String UPSERT_ROW = """
      Add a row, or replace the whole data of the row with the same key: fields you leave out are removed. \
      Returns the row's data.""";
  static final String UPDATE_ROW = """
      Change fields of one existing row in one atomic write, with the same operations as updateScratchPad. \
      Each operation names top-level fields; a field goes in one operation only. The key field cannot change. \
      Returns { applied, row }: applied=false means a setOnce field is already held and nothing changed. \
      A write that could take the row over 8 KB is refused.""";
  static final String DELETE_ROW = "Delete one row by its key. Returns the key.";
  static final String FIND_ROWS = """
      Find rows of one of the project's tables. Saves the matching rows' data, at most limit rows, to a file under \
      results/ and returns it whole when short, else a preview. Whole rows unless fields names some. Filter, sort \
      and fields name the row's fields directly.""";
  public static final String FIND_ROWS_FILTER = """
      Optional MongoDB query filter as JSON text, for example {"price": {"$lt": 100}, "status": "seen"}. \
      Operators:\s""" + TableService.FILTER_OPERATOR_NAMES + ". Omit it for every row";
  public static final String FIND_ROWS_SORT = """
      Optional sort as JSON text: field names to 1 (ascending) or -1 (descending), for example {"price": -1}""";
  public static final String FIND_ROWS_FIELDS = """
      Optional field names to return, for example ["status", "price"]; omit it for whole rows. Name only the fields \
      you need: to check which keys exist, name just the key field""";
  public static final String FIND_ROWS_LIMIT = "Optional maximum rows to return, 1 to " + TableService.FIND_MAX_LIMIT
      + "; defaults to " + TableService.FIND_DEFAULT_LIMIT;
  static final String AGGREGATE_ROWS = """
      Answer a question over one of the project's tables (counts, totals, group-bys) with a MongoDB aggregation \
      pipeline. The stages see each row's fields directly, and only this table's rows. Saves the result documents \
      to a file under results/ and returns it whole when short, else a preview. Read-only. At most\s"""
      + TableService.FIND_MAX_LIMIT + " documents";
  public static final String AGGREGATE_ROWS_PIPELINE = """
      MongoDB aggregation pipeline as a JSON array of stages, for example [{"$match": {"status": "approved"}}, \
      {"$group": {"_id": "$brand", "n": {"$sum": 1}}}, {"$sort": {"n": -1}}]. Stages:\s""" + TableService.STAGE_NAMES
      + ". No joins: aggregate each table in its own call";

  // addNote
  static final String ADD_NOTE = """
      Add a freeform note to the run's timeline; with notifyMembers, also send it to the project's members. \
      Fire-and-forget; returns the event id.""";
  static final String ADD_NOTE_MESSAGE = "The note text (Markdown supported); its first line is the notification title";
  static final String ADD_NOTE_NOTIFY = """
      true: the project's members are notified in-app, by email and in the project's Slack channels (when picked) — for \
      results, reports or things they must know. false: timeline only. Never notify for progress or turn status""";

  // reportException
  static final String REPORT_EXCEPTION = """
      Report a business-process exception on the run's timeline. \
      Optionally transition the run along a declared exit — a failure-group terminal step closes the run with \
      that reason.""";
  static final String REPORT_EXCEPTION_MESSAGE = "What went wrong";
  static final String REPORT_EXCEPTION_DETAIL = "Freeform structured detail on the cause";

  // requestApproval
  static final String REQUEST_APPROVAL = """
      Request human sign-off on an action. \
      Opens a gate: the run parks WAITING and your turn ends here — the decision resumes you later \
      (never poll for it).""";
  static final String REQUEST_APPROVAL_SUMMARY = "What needs approval (Markdown supported)";
  static final String REQUEST_APPROVAL_RECOMMENDATION = """
      Your recommended outcome, with optional confidence (0-1) and rationale. reasonCode only with REJECT; \
      note is required for EDIT_AND_APPROVE, ESCALATE and REQUEST_MORE_INFO""";

  // requestElicitation
  static final String REQUEST_ELICITATION = """
      Ask a human for structured input via a form. \
      Opens a gate: the run parks WAITING and your turn ends here — the answers resume you later \
      (never poll for them).""";
  static final String REQUEST_ELICITATION_SUMMARY = "What input is needed (Markdown supported)";
  static final String REQUEST_ELICITATION_FIELDS = """
      Form fields to elicit; answers are validated per field server-side. \
      Each field's `type` is exactly one of: Text, TextArea, Number, Slider, Select, Multiselect, DateField, Time, \
      DateTime, Switch, FileField (asks the human to upload a file; `multiple` allows several).""";
  static final String REQUEST_ELICITATION_RECOMMENDATION = """
      Per-field suggested values (`value` doubles as the pre-fill); every fieldId must match a declared field""";

  // readAttachment
  static final String READ_ATTACHMENT = """
      Read PDFs and images natively: the files arrive as document/image parts on your next message. \
      Pass every file you need in one call (up to 15), and call it alone — no other tool in the same round. \
      To view a file you made or downloaded, attachFiles it first (area WORKING). \
      Office documents are already text under extracted/; use Read there.""";
  static final String READ_ATTACHMENT_PATHS = """
      Paths, 1 to 15, relative to the workspace or absolute: input/<name>, working/<name>, output/<name>, agent/<name> or project/<name>""";

  // attachFiles
  static final String ATTACH_FILES = """
      Put workspace files on the run. Area WORKING shows them to the team; area OUTPUT publishes them as the \
      result. A name already in working or output is refused unless replace is true. \
      A working/<name> path with area OUTPUT moves that file to output. \
      Returns each file's path on the run, for a gate's attachments. \
      Attach each file once; do not attach again to change the order.""";
  static final String ATTACH_FILES_PATHS = "Workspace file paths, 1 to 30, relative or absolute";
  static final String ATTACH_FILES_AREA = "WORKING or OUTPUT";
  static final String ATTACH_FILES_REPLACE = "true to replace a working or output file of the same name; default false";
  static final String PUBLISH = """
      true to also publish to the project's Results page (a report alone, without its datasets); a run that another \
      agent started cannot publish; default false""";

  // startRuns
  static final String START_RUNS = """
      Start runs of another agent of this project, one run per entry of `runs`. \
      Without `wait`, the runs go on by themselves: you get only their ids, never a result, and you continue. \
      With `wait`, this run waits for them: end your turn, and their results arrive as an event on your next turn. \
      Refused when this run is too many levels below the first run, or when the agent is this run's own or the \
      agent of a run above it. If the process needs that call, report it with reportException.""";
  static final String START_RUNS_WAIT = """
      Wait for the runs and get their results. ALL: wait for every run, failures included. ALL_SUCCESSFUL: wait \
      for every run, but end at the first failure and cancel the rest. ANY_SUCCESSFUL: end at the first success and \
      cancel the rest; if none succeeds, wait for all. Omit it to start the runs and go on.""";
  static final String START_RUNS_AGENT = "Name of the agent, as listed under Other agents in this project";
  static final String START_RUNS_RUNS = """
      The runs to start, 1 or more. Each has a `name` for the board, and its own input: `text` (the request, \
      Markdown), `data` (key-value fields) and `files` (paths of any workspace files, relative or absolute; each is \
      copied to the new run as an input file, and names must be distinct within one run). Only `name` is required.""";
}
