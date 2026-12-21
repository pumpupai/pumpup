import { LayoutGrid } from "lucide-react";
import { DynamicIcon, type IconName, iconNames } from "lucide-react/dynamic";

/// Lucide's own default weight, so a project's icon reads at small sizes.
const PROJECT_ICON_STROKE = 2;

/// `strokeWidth` thins the glyph where it is drawn large (the rail).
type Props = { icon: string; size?: number; strokeWidth?: number };

/// A project's icon: its Lucide name as that glyph, or the default glyph for a name Lucide lacks.
export function ProjectIcon(p: Props) {
  const size = p.size ?? 18;
  const strokeWidth = p.strokeWidth ?? PROJECT_ICON_STROKE;
  if (isIconName(p.icon)) {
    return (
      <DynamicIcon
        fallback={() => <DefaultIcon size={size} strokeWidth={strokeWidth} />}
        name={p.icon}
        size={size}
        strokeWidth={strokeWidth}
      />
    );
  }
  return <DefaultIcon size={size} strokeWidth={strokeWidth} />;
}

function isIconName(name: string): name is IconName {
  return (iconNames as readonly string[]).includes(name);
}

function DefaultIcon(p: { size: number; strokeWidth: number }) {
  return <LayoutGrid size={p.size} strokeWidth={p.strokeWidth} />;
}
