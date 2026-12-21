package pumpup.core.integration;

import module java.base;
import org.jspecify.annotations.Nullable;

/// The MCP servers we list: the settings page's picker and the assistant's suggestions.
public final class McpProviders {
  private McpProviders() {
  }

  /// One listed server; `key` is sent as `connectStart.provider`, stored on the row, and seeds the tool-prefix label.
  /// Keys are stable once shipped.
  /// 
  /// @param domain The brand site (for the logo), not the MCP host.
  /// @param iconUrl Overrides the favicon where the brand site's is generic (Google products all serve the same "G").
  public record McpProvider(String key, String name, String domain, String mcpUrl, @Nullable String iconUrl) {
  }

  /// Providers that connect with OAuth over streamable HTTP: DCR or CIMD, or a registered client whose `mcpUrl`
  /// matches a server in `app.mcp.clients`. Sorted by name.
  public static final List<McpProvider> PROVIDERS = List.of(
      new McpProvider("airtable", "Airtable", "airtable.com", "https://mcp.airtable.com/mcp", null),
      new McpProvider("amplitude", "Amplitude", "amplitude.com", "https://mcp.amplitude.com/mcp", null),
      new McpProvider("apollo", "Apollo", "apollo.io", "https://mcp.apollo.io/mcp", null),
      new McpProvider("asana", "Asana", "asana.com", "https://mcp.asana.com/v2/mcp", null),
      new McpProvider("atlassian", "Atlassian", "atlassian.com", "https://mcp.atlassian.com/v1/mcp", null),
      new McpProvider("attio", "Attio", "attio.com", "https://mcp.attio.com/mcp", null),
      new McpProvider("buildkite", "Buildkite", "buildkite.com", "https://mcp.buildkite.com/mcp", null),
      new McpProvider("calendly", "Calendly", "calendly.com", "https://mcp.calendly.com", null),
      new McpProvider("canva", "Canva", "canva.com", "https://mcp.canva.com/mcp", null),
      new McpProvider("clay", "Clay", "clay.com", "https://api.clay.com/v3/mcp", null),
      new McpProvider("clickup", "ClickUp", "clickup.com", "https://mcp.clickup.com/mcp", null),
      new McpProvider("close", "Close", "close.com", "https://mcp.close.com/mcp", null),
      new McpProvider("cloudflare", "Cloudflare", "cloudflare.com", "https://bindings.mcp.cloudflare.com/mcp", null),
      new McpProvider("dropbox", "Dropbox", "dropbox.com", "https://mcp.dropbox.com/mcp", null),
      new McpProvider("figma", "Figma", "figma.com", "https://mcp.figma.com/mcp", null),
      new McpProvider("fireflies", "Fireflies", "fireflies.ai", "https://api.fireflies.ai/mcp", null),
      new McpProvider("getprospect", "GetProspect", "getprospect.com", "https://api.getprospect.com/mcp", null),
      new McpProvider("github", "GitHub", "github.com", "https://api.githubcopilot.com/mcp/", null),
      new McpProvider("gmail", "Gmail", "mail.google.com", "https://gmailmcp.googleapis.com/mcp/v1",
          "https://ssl.gstatic.com/images/branding/product/2x/gmail_2020q4_48dp.png"),
      new McpProvider("gong", "Gong", "gong.io", "https://mcp.gong.io/mcp", null),
      new McpProvider("google_calendar", "Google Calendar", "calendar.google.com",
          "https://calendarmcp.googleapis.com/mcp/v1",
          "https://ssl.gstatic.com/images/branding/product/2x/calendar_2020q4_48dp.png"),
      new McpProvider("google_contacts", "Google Contacts", "contacts.google.com",
          "https://people.googleapis.com/mcp/v1",
          "https://ssl.gstatic.com/images/branding/product/2x/contacts_2022_48dp.png"),
      new McpProvider("google_docs", "Google Docs", "docs.google.com", "https://docsmcp.googleapis.com/mcp/v1",
          "https://ssl.gstatic.com/images/branding/product/2x/docs_2020q4_48dp.png"),
      new McpProvider("google_drive", "Google Drive", "drive.google.com", "https://drivemcp.googleapis.com/mcp/v1",
          "https://ssl.gstatic.com/images/branding/product/2x/drive_2020q4_48dp.png"),
      new McpProvider("google_sheets", "Google Sheets", "sheets.google.com", "https://sheetsmcp.googleapis.com/mcp/v1",
          "https://ssl.gstatic.com/images/branding/product/2x/sheets_2020q4_48dp.png"),
      new McpProvider("google_slides", "Google Slides", "slides.google.com", "https://slidesmcp.googleapis.com/mcp/v1",
          "https://ssl.gstatic.com/images/branding/product/2x/slides_2020q4_48dp.png"),
      new McpProvider("granola", "Granola", "granola.ai", "https://mcp.granola.ai/mcp", null),
      new McpProvider("greenhouse", "Greenhouse", "greenhouse.com", "https://mcp.greenhouse.io/mcp", null),
      new McpProvider("higgsfield", "Higgsfield", "higgsfield.ai", "https://mcp.higgsfield.ai/mcp", null),
      new McpProvider("hubspot", "HubSpot", "hubspot.com", "https://mcp.hubspot.com", null),
      new McpProvider("incident_io", "incident.io", "incident.io", "https://mcp.incident.io/mcp", null),
      new McpProvider("klaviyo", "Klaviyo", "klaviyo.com", "https://mcp.klaviyo.com/mcp", null),
      new McpProvider("linear", "Linear", "linear.app", "https://mcp.linear.app/mcp", null),
      new McpProvider("loops", "Loops", "loops.so", "https://mcp.loops.so/mcp", null),
      new McpProvider("mercury", "Mercury", "mercury.com", "https://mcp.mercury.com/mcp", null),
      new McpProvider("miro", "Miro", "miro.com", "https://mcp.miro.com/", null),
      new McpProvider("mixpanel", "Mixpanel", "mixpanel.com", "https://mcp.mixpanel.com/mcp", null),
      new McpProvider("monday", "monday.com", "monday.com", "https://mcp.monday.com/mcp", null),
      new McpProvider("neon", "Neon", "neon.tech", "https://mcp.neon.tech/mcp", null),
      new McpProvider("netlify", "Netlify", "netlify.com", "https://netlify-mcp.netlify.app/mcp", null),
      new McpProvider("notion", "Notion", "notion.so", "https://mcp.notion.com/mcp", null),
      new McpProvider("paypal", "PayPal", "paypal.com", "https://mcp.paypal.com/mcp", null),
      new McpProvider("posthog", "PostHog", "posthog.com", "https://mcp.posthog.com/mcp", null),
      new McpProvider("pylon", "Pylon", "usepylon.com", "https://mcp.usepylon.com", null),
      new McpProvider("ramp", "Ramp", "ramp.com", "https://mcp.ramp.com/mcp", null),
      new McpProvider("resend", "Resend", "resend.com", "https://mcp.resend.com/mcp", null),
      new McpProvider("sentry", "Sentry", "sentry.io", "https://mcp.sentry.dev/mcp", null),
      new McpProvider("smartlead", "Smartlead", "smartlead.ai", "https://mcp.smartlead.ai/mcp", null),
      // [tmp slack] via the sandbox CLI until the Marketplace listing (pumpupai/monorepo#250)
      new McpProvider("slack", "Slack", "slack.com", "https://mcp.slack.com/mcp", null),
      new McpProvider("square", "Square", "squareup.com", "https://mcp.squareup.com/mcp", null),
      new McpProvider("stripe", "Stripe", "stripe.com", "https://mcp.stripe.com", null),
      new McpProvider("supabase", "Supabase", "supabase.com", "https://mcp.supabase.com/mcp", null),
      new McpProvider("todoist", "Todoist", "todoist.com", "https://ai.todoist.net/mcp", null),
      new McpProvider("vanta", "Vanta", "vanta.com", "https://mcp.vanta.com/mcp", null),
      new McpProvider("vercel", "Vercel", "vercel.com", "https://mcp.vercel.com", null),
      new McpProvider("webflow", "Webflow", "webflow.com", "https://mcp.webflow.com/mcp", null),
      new McpProvider("wix", "Wix", "wix.com", "https://mcp.wix.com/mcp", null),
      new McpProvider("zapier", "Zapier", "zapier.com", "https://mcp.zapier.com/api/mcp/mcp", null));
}
