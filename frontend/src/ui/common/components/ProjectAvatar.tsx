import { useId } from "react";
import { clayColour } from "@/ui/common/clay";
import classes from "./ProjectAvatar.module.css";
import { ProjectIcon } from "./ProjectIcon";

/// A project's button in the 32 box, after a pressable 3D button: its face and the side below it (its height off the
/// page). Pressed, the face sinks 4 into the side (ProjectAvatar.module.css).
const BUTTON = { x: 2, y: 1.5, w: 28, h: 24, r: 7, side: 5 };

type Props = {
  projectId: string;
  /// The project's name, for the initials on its button.
  name: string;
  /// The Lucide name the project builder stored; any name works, an unknown one gets the neutral glyph.
  icon: string;
  /// The avatar's width and height.
  size: number;
  /// The project that is open: its button is held pressed, in its full colour.
  selected?: boolean;
};

/// A project as a chunky pressable button in its own colour, after react-tilt-button: a face on a side, a faint diagonal
/// glare across the face, and a legend as a Windows function key's: the initials small in the top-left corner, the glyph
/// below in the middle. The open project's button is held pressed, its face sunk into its side; any other is a touch
/// quieter, and tilts a little on hover and squashes as it's clicked.
export function ProjectAvatar(p: Props) {
  // Each avatar names its own clip: the same project may be drawn twice at once.
  const id = useId();
  const look = buttonLook(p.selected ?? false, clayColour(p.projectId));
  const b = BUTTON;
  const face = { height: b.h, rx: b.r, width: b.w, x: b.x, y: b.y };
  return (
    <svg
      aria-hidden
      className={classes.avatar}
      data-dim={!p.selected || undefined}
      height={p.size}
      viewBox="0 0 32 32"
      width={p.size}
    >
      <defs>
        <clipPath id={`${id}-face`}>
          <rect {...face} />
        </clipPath>
        <linearGradient id={`${id}-shade`} x1={0} x2={0} y1={0} y2={1}>
          <stop offset={0} stopColor={look.faceTop} />
          <stop offset={1} stopColor={look.face} />
        </linearGradient>
      </defs>
      {/* The side: the face's shape again, lower by the button's height. */}
      <rect {...face} fill={look.side} y={b.y + b.side} />
      <g className={classes.buttonFace} data-pressed={p.selected || undefined}>
        <rect {...face} fill={`url(#${id}-shade)`} />
        <g clipPath={`url(#${id}-face)`}>
          <path d="M8 -2L18 -2L6 30L-4 30Z" fill="white" opacity={0.09} />
        </g>
        {/* The border, drawn inside the face's edge so it doesn't spill over the side. */}
        <rect
          fill="none"
          height={b.h - BORDER}
          rx={b.r - BORDER / 2}
          stroke={look.border}
          strokeWidth={BORDER}
          width={b.w - BORDER}
          x={b.x + BORDER / 2}
          y={b.y + BORDER / 2}
        />
        {/* The legend as on a Windows function key: the initials small in the top-left corner, as "F12" sits, and the
        glyph below in the middle. */}
        <text
          dominantBaseline="central"
          fill="white"
          fontSize={4}
          fontWeight={700}
          opacity={0.9}
          x={b.x + 3.6}
          y={b.y + 4}
        >
          {projectInitials(p.name)}
        </text>
        <g color="white" transform={`translate(${16 - 5.5} ${b.y + 8.6})`}>
          <ProjectIcon icon={p.icon} size={11} strokeWidth={2.5} />
        </g>
      </g>
    </svg>
  );
}

/// The fine light border round a button's face.
const BORDER = 0.6;

/// A button's colours: its face, shading from `faceTop` at the top down to `face`, its side, and the border round its
/// face. The open project's is in its full colour; any other a touch lighter (with the slight desaturation on a dimmed
/// avatar, ProjectAvatar.module.css), so it steps back without going grey.
function buttonLook(open: boolean, colour: { from: string; to: string }) {
  const lighter = (amount: number) => `color-mix(in oklab, ${colour.from} ${100 - amount}%, white)`;
  const side = `color-mix(in oklab, ${colour.to} 85%, black)`;
  return open
    ? { face: colour.from, faceTop: lighter(8), side, border: lighter(11) }
    : { face: lighter(8), faceTop: lighter(14), side, border: lighter(18) };
}

/// Up to two letters for the project: the first of its first two words ("Batch Research Lab" is "BR").
function projectInitials(name: string): string {
  return name
    .split(/\s+/)
    .filter((word) => word.length > 0)
    .slice(0, 2)
    .map((word) => word[0].toUpperCase())
    .join("");
}

/// "Build new project" as a ghost key: a key the same size and shape as the projects' but empty: a pale see-through face with a
/// fine solid rim and a bold plus, on a pale solid side, in the text colour. It tilts and presses like the projects' keys,
/// held pressed while its page is open. It fits the row but reads as a slot to add one, never a project.
export function NewProjectAvatar(p: { active: boolean; size: number }) {
  const b = BUTTON;
  const face = { height: b.h, rx: b.r, width: b.w, x: b.x, y: b.y };
  const centre = { x: b.x + b.w / 2, y: b.y + b.h / 2 };
  return (
    <svg aria-hidden className={classes.avatar} height={p.size} viewBox="0 0 32 32" width={p.size}>
      {/* The side: the face's shape again, lower by the key's height, solid so the key keeps its depth. */}
      <rect {...face} fill="currentColor" fillOpacity={0.14} y={b.y + b.side} />
      <g className={classes.buttonFace} data-pressed={p.active || undefined}>
        {/* The face: the page's own ground, so the side doesn't show through, tinted faintly. */}
        <rect {...face} fill="var(--mantine-color-body)" />
        <rect {...face} fill="currentColor" fillOpacity={0.04} />
        {/* The rim, drawn inside the face's edge. */}
        <rect
          fill="none"
          height={b.h - 1}
          rx={b.r - 0.5}
          stroke="currentColor"
          strokeOpacity={0.3}
          strokeWidth={1}
          width={b.w - 1}
          x={b.x + 0.5}
          y={b.y + 0.5}
        />
        <path
          d={`M${centre.x - 4.5} ${centre.y}H${centre.x + 4.5}M${centre.x} ${centre.y - 4.5}V${centre.y + 4.5}`}
          stroke="currentColor"
          strokeLinecap="round"
          strokeWidth={2.2}
        />
      </g>
    </svg>
  );
}
