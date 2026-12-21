import { Box, useComputedColorScheme, useMantineTheme } from "@mantine/core";
import { useEffect, useRef, useState } from "react";
import { loader } from "vega";
import embed, { type Result, type VisualizationSpec } from "vega-embed";
import { expressionInterpreter } from "vega-interpreter";
import { mkChartConfig, REPORT_CHART_THEME } from "./reportChartTheme";
import type { Chart } from "./reportTypes";
import { BlockError, type DatasetRows, type FileLookup, WithDataset } from "./WithDataset";

/// A loader that refuses every URL, so a spec cannot pull in data or images from outside the report.
const NO_URL_LOADER = mkNoUrlLoader();

function mkNoUrlLoader() {
  const l = loader();
  l.sanitize = () => Promise.reject(new Error("A report chart cannot load URLs"));
  return l;
}

/// A Vega-Lite chart over one of the report's datasets.
export function ChartBlock(p: { block: Chart; file: FileLookup }) {
  return (
    <WithDataset file={p.file} name={p.block.dataset}>
      {(d) => <VegaChart dataset={p.block.dataset} rows={d.rows} spec={p.block.spec} />}
    </WithDataset>
  );
}

/// Embeds the spec with the rows as its named dataset; re-embeds when the colour scheme changes.
function VegaChart(p: { spec: object; dataset: string; rows: DatasetRows["rows"] }) {
  const ref = useRef<HTMLDivElement>(null);
  const theme = useMantineTheme();
  const scheme = useComputedColorScheme("light");
  const [error, setError] = useState<string>();
  useEffect(() => {
    let gone = false;
    let result: Result | undefined;
    // The rows go in the spec, not `view.data`: Vega sizes the chart and its labels on the first render only.
    // `usermeta.embedOptions` would override the options below, so the report's is dropped.
    const spec = {
      width: "container",
      ...p.spec,
      usermeta: undefined,
      datasets: { [p.dataset]: p.rows },
    } as VisualizationSpec;
    const options = {
      actions: false,
      renderer: "svg",
      theme: REPORT_CHART_THEME,
      config: mkChartConfig(theme, scheme),
      tooltip: { theme: scheme },
      loader: NO_URL_LOADER,
      ast: true,
      expr: expressionInterpreter,
    } as const;
    function show(r: Result) {
      result = r;
      if (gone) {
        r.finalize();
      }
    }
    // biome-ignore lint/style/noNonNullAssertion: the ref is set before effects run
    embed(ref.current!, spec, options)
      .then(show)
      .catch((e: unknown) => setError(String(e)));
    return () => {
      gone = true;
      result?.finalize();
    };
  }, [p.spec, p.dataset, p.rows, theme, scheme]);
  return error ? <BlockError>{error}</BlockError> : <Box ref={ref} w="100%" />;
}
