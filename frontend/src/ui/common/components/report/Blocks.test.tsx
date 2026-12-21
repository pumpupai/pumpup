import { render, screen, userEvent } from "@test-utils";
import { Blocks, type ReportBlock } from "./Blocks";

const BLOCKS: ReportBlock[] = [
  { type: "markdown", id: "intro", title: "Summary", text: "Sales are **up**." },
  {
    type: "group",
    id: "kpis",
    columns: 2,
    blocks: [
      { type: "metric", id: "rev", label: "Revenue", value: "$1.2M", change: "+4%", intent: "positive" },
      { type: "metric", id: "churn", label: "Churn", value: "2%" },
    ],
  },
  {
    type: "select",
    id: "tabs",
    blocks: [
      { type: "markdown", id: "east", title: "East", text: "East text" },
      { type: "markdown", id: "west", title: "West", text: "West text" },
    ],
  },
  { type: "toggle", id: "more", title: "Notes", blocks: [{ type: "markdown", id: "note", text: "Hidden note" }] },
  { type: "media", id: "logo", src: "logo.png" },
];

function renderBlocks() {
  render(<Blocks blocks={BLOCKS} file={() => undefined} />);
}

describe("Blocks", () => {
  it("renders markdown under its title, and metrics with their change", () => {
    renderBlocks();
    screen.getByRole("heading", { name: "Summary" });
    expect(screen.getByText("up").tagName).toBe("STRONG");
    screen.getByText("$1.2M");
    screen.getByText("+4%");
    screen.getByText("2%");
  });

  it("shows one tab at a time, labelled by the child's title", async () => {
    renderBlocks();
    expect(screen.getByRole("tabpanel").textContent).toBe("East text");
    await userEvent.click(screen.getByRole("tab", { name: "West" }));
    expect(screen.getByRole("tabpanel").textContent).toBe("West text");
  });

  it("keeps a toggle closed until its title is clicked", async () => {
    renderBlocks();
    const control = screen.getByRole("button", { name: "Notes" });
    expect(control.getAttribute("aria-expanded")).toBe("false");
    await userEvent.click(control);
    expect(control.getAttribute("aria-expanded")).toBe("true");
  });

  it("shows an unknown file on its block only", () => {
    renderBlocks();
    screen.getByText('Unknown file "logo.png"');
  });
});
