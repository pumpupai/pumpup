import {
  Bot,
  Cable,
  ClipboardList,
  FileText,
  Inbox,
  type LucideIcon,
  Settings,
  Sparkles,
  Table2,
  Zap,
} from "lucide-react";
import type { NavBadge, NavKind } from "./ProjectPaneViewModel";

/// Each project page's icon, the same in the desktop pane and the phone's bottom bar and More sheet.
export const NAV_ICONS: Record<NavKind, LucideIcon> = {
  chat: Sparkles,
  inbox: Inbox,
  playbook: Bot,
  results: FileText,
  tables: Table2,
  forms: ClipboardList,
  triggers: Zap,
  connections: Cable,
  settings: Settings,
};

/// A phone tab's badge on its icon: the count, or the small dot; a total (no call to act) shows nothing there.
export function phoneIndicator(badge: NavBadge): { shown: boolean; label: number | undefined; size: number } {
  switch (badge?.type) {
    case "count":
      return { shown: true, label: badge.n, size: 16 };
    case "dot":
      return { shown: true, label: undefined, size: 8 };
    case "total":
    case undefined:
      return { shown: false, label: undefined, size: 8 };
  }
}
