/// Kept apart from `hooks/reports.ts`, so checking a file's type does not pull hyparquet into the main bundle.
export const REPORT_CONTENT_TYPE = "application/vnd.pumpup.report+json";

/// Whether a file is a saved report, shown in the report modal.
export function isReport(a: { contentType: string } | undefined): boolean {
  return a?.contentType === REPORT_CONTENT_TYPE;
}

/// Whether a file is Markdown, shown in the report modal as a one-block report.
export function isMarkdown(a: { contentType: string } | undefined): boolean {
  return a?.contentType === "text/markdown";
}
