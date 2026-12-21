import type { MantineTheme } from "@mantine/core";
import type { Config } from "vega-lite";

/// The categorical series colours, as Mantine colour names.
const PALETTE = ["blue", "orange", "teal", "rose", "violet", "lime", "amber", "cyan"] as const;

/// The base `vega-themes` preset layered beneath `mkChartConfig`.
export const REPORT_CHART_THEME = "vox" as const;

/// The report charts' Vega-Lite config overlay on `REPORT_CHART_THEME`: Oatmeal Mantine font and palette,
/// horizontal X labels, and full light/dark colour overrides. Hex values, as Vega draws SVG attributes.
export function mkChartConfig(t: MantineTheme, scheme: "light" | "dark"): Config {
  const dark = scheme === "dark";
  const ink = dark ? t.colors.dark[1] : t.colors.gray[7];
  const mutedInk = dark ? t.colors.dark[2] : t.colors.gray[5];
  const titleInk = dark ? t.colors.dark[0] : t.colors.gray[9];
  const line = dark ? t.colors.dark[4] : t.colors.paper[4];
  const category = PALETTE.map((c) => t.colors[c][dark ? 4 : 6]);
  const primary = category[0];
  const ramp = dark
    ? [t.colors.blue[9], t.colors.blue[6], t.colors.blue[3]]
    : [t.colors.blue[1], t.colors.blue[5], t.colors.blue[8]];
  const diverging = dark
    ? [t.colors.rose[4], t.colors.dark[4], t.colors.blue[4]]
    : [t.colors.rose[6], t.colors.paper[2], t.colors.blue[6]];

  return {
    background: "transparent",
    font: t.fontFamily,
    view: { stroke: null },
    mark: { color: primary },
    arc: { color: primary },
    area: { color: primary },
    bar: { color: primary, cornerRadiusEnd: 3 },
    circle: { color: primary },
    line: { color: primary, strokeWidth: 2 },
    point: { color: primary, filled: true, size: 40 },
    rect: { color: primary },
    rule: { color: ink },
    square: { color: primary },
    geoshape: { color: primary },
    text: { color: ink },
    tick: { color: primary },
    axis: {
      domainColor: line,
      gridColor: line,
      tickColor: line,
      labelColor: ink,
      titleColor: ink,
      labelFontSize: 11,
      titleFontSize: 12,
      titleFontWeight: 500,
      titlePadding: 8,
      labelPadding: 6,
    },
    axisX: { labelAngle: 0, labelOverlap: "parity" },
    axisY: { ticks: false, labelPadding: 6 },
    header: { labelColor: ink, titleColor: ink },
    legend: {
      labelColor: ink,
      titleColor: ink,
      symbolType: "circle",
      titleFontWeight: 500,
    },
    title: {
      color: titleInk,
      subtitleColor: mutedInk,
      fontSize: 14,
      fontWeight: 600,
      anchor: "start",
    },
    range: {
      category,
      ramp,
      heatmap: ramp,
      diverging,
    },
  };
}
