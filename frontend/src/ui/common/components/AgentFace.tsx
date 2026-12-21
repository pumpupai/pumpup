import { useId } from "react";
import { clayColour, edge, headPath, seededRandom } from "@/ui/common/clay";
import classes from "./AgentFace.module.css";

/// The mascot's eyes.
const CREAM = "#fbf6ef";

/// The head's corners in a 32 box, before each agent's wobble: about 24 across, centred.
const CORNERS = [
  { x: 4, y: 4.5 },
  { x: 28, y: 4.5 },
  { x: 28, y: 27.5 },
  { x: 4, y: 27.5 },
];
const CENTRE = { x: 16, y: 16 };

/// An agent's face: Pump Up's little mascot, a clay head wonky in its own way, in the agent's colour, with two tall
/// cream eyes. Both come from the agent's id, so an agent looks the same everywhere. Matte clay, drawn inline.
export function AgentFace(p: { agentId: string; name: string; size: number }) {
  // Each face names its own clip: the same agent may be drawn twice at once.
  const id = useId();
  const colour = clayColour(p.agentId).from;
  const face = agentHead(p.agentId);
  return (
    <svg aria-label={p.name} className={classes.face} height={p.size} role="img" viewBox="0 0 32 32" width={p.size}>
      <defs>
        <clipPath id={`${id}-head`}>
          <path d={face.head} />
        </clipPath>
      </defs>
      <path d={face.head} fill={colour} />
      {/* Clay modelling in crisp vector, no blur: the head's own outline drawn again inside it, nudged down-right in
      light (a catch on the top-left edge) and up-left in shade (a press on the bottom-right edge). */}
      <g clipPath={`url(#${id}-head)`} fill="none" strokeWidth={2.4}>
        <path d={face.head} stroke="rgb(255 255 255 / 0.28)" transform="translate(1 1.1)" />
        <path d={face.head} stroke="rgb(30 16 8 / 0.2)" transform="translate(-1 -1.1)" />
      </g>
      <path d={face.head} fill="none" stroke={edge(colour)} strokeWidth={0.9} />
      <ellipse cx={face.leftEye.x} cy={face.leftEye.y} fill={CREAM} rx={2} ry={3.1} />
      <ellipse cx={face.rightEye.x} cy={face.rightEye.y} fill={CREAM} rx={2} ry={3.1} />
    </svg>
  );
}

/// Each agent's own wonk, the same every time for the same agent: its corners nudged, its corners rounded and its sides
/// bowed by a little more or less, its eyes shifted together.
function agentHead(agentId: string) {
  const next = seededRandom(agentId);
  const jitter = (amount: number) => (next() * 2 - 1) * amount;
  const corners = CORNERS.map((c) => ({ x: c.x + jitter(0.9), y: c.y + jitter(0.9) }));
  // The eyes stay level and the same size (tall ovals), so the face reads as friendly however the head leans.
  const eyeY = 14 + jitter(0.6);
  const eyeX = 16 + jitter(0.6);
  return {
    head: headPath(corners, CENTRE, 5 + next() * 1.5, () => jitter(0.7)),
    leftEye: { x: eyeX - 4, y: eyeY },
    rightEye: { x: eyeX + 4, y: eyeY },
  };
}
