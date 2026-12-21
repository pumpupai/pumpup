import type { ReactElement } from "react";

export type EmptyProps = Record<string, never>;

export const EMPTY_VIEW = null as unknown as ReactElement;
