import {
  ActionIcon,
  Button,
  Card,
  type CSSVariablesResolver,
  createTheme,
  Input,
  type MantineColorsTuple,
  Modal,
  NavLink,
  Paper,
  rem,
  SegmentedControl,
  virtualColor,
} from "@mantine/core";
import {
  amber,
  blue,
  cyan,
  emerald,
  fuchsia,
  green,
  indigo,
  lime,
  mauve,
  mist,
  olive,
  orange,
  pink,
  purple,
  red,
  rose,
  sky,
  stone,
  taupe,
  teal,
  violet,
} from "./theme/tailwindColors";
import classes from "./theme.module.css";

/// Warm "Oatmeal" dark surfaces — Mantine's stock `dark` ramp is cool-neutral, which drops the warm
/// olive identity in dark mode. This olive-tinted ramp keeps surfaces warm while tracking the stock
/// ramp's lightness step by step (shades 4–9 carry borders, paper, body and the shell ground — a
/// darker ramp there collapses the surface contrast).
const oatmealDark: MantineColorsTuple = [
  "#eae7e0",
  "#c5c2b9",
  "#a6a298",
  "#736f65",
  "#45423a",
  "#3a3730",
  "#2c2a24",
  "#23211b",
  "#1d1b16",
  "#141310",
];

/// The mock's warm surfaces, light to dark — 0 card, 1 page, 2 sidebar ground, 3 hover, 4 hairline,
/// 5 card border, 7 muted text, 9 ink. Named on its own so Mantine's `gray` (every component's
/// neutral) is untouched; the shell and the redesigned screens pick these shades explicitly.
const paper: MantineColorsTuple = [
  "#fffef8",
  "#f7f6ef",
  "#eeede4",
  "#e5e6d8",
  "#dad9c9",
  "#c9ccb7",
  "#929b74",
  "#737563",
  "#4e543d",
  "#303328",
];

/// The mock's green tint, light to dark — 0 a stage tile, 1 the status strip ground, 2 the strip's border, 6
/// the running dot.
const sage: MantineColorsTuple = [
  "#f0f1e7",
  "#eef1e5",
  "#cbd2b9",
  "#b0b892",
  "#949f73",
  "#6b7353",
  "#4c7a48",
  "#465232",
  "#3b4529",
  "#2a3120",
];

/// Tailwind ramps override Mantine's named colours (we prefer Tailwind's palette). `olive` is the warm
/// oatmeal neutral (Mantine `gray`); the rest keep their Mantine names so call sites are unchanged.
const colors = {
  gray: olive,
  /// Warm dark surfaces (see `oatmealDark`), replacing Mantine's cool-neutral default `dark`.
  dark: oatmealDark,
  blue,
  red,
  green,
  yellow: amber,
  orange,
  cyan,
  teal,
  grape: purple,
  violet,
  indigo,
  pink,
  /// Extra Tailwind ramps registered as named accents for status / step badges.
  olive,
  emerald,
  amber,
  sky,
  lime,
  rose,
  fuchsia,
  purple,
  stone,
  mauve,
  mist,
  taupe,
  paper,
  sage,
  /// Olive reversed — the dark-mode primary ramp, so the same `primaryShade` lands on a light fill
  /// (shade 6 = olive-3) with the lighter hover step above it. Only a virtual colour gets a per-scheme
  /// `--mantine-color-primary-contrast` (a plain ramp's `autoContrast` reads the light shade for both
  /// schemes); `primaryShade` itself must stay one value, since it sets the default shade of *every*
  /// theme colour (`color="red"`), not just the primary.
  oliveInverse: [
    olive[9],
    olive[8],
    olive[7],
    olive[6],
    olive[5],
    olive[4],
    olive[3],
    olive[2],
    olive[1],
    olive[0],
  ] as MantineColorsTuple,
  primary: virtualColor({ name: "primary", light: "olive", dark: "oliveInverse" }),
};

/// The app font — self-hosted Inter, the variable font (imported in `App.tsx`).
const fontFamily = '"Inter Variable", system-ui, -apple-system, sans-serif';

/// The mock's surfaces as one set of per-scheme CSS variables, so every screen reads the same value in both
/// schemes: the shell ground, the page, a card, a card's border, the hairline, and a quiet count pill.
export const cssVariablesResolver: CSSVariablesResolver = (t) => ({
  variables: {},
  light: {
    "--pu-ground": t.colors.paper[2],
    "--pu-page": t.colors.paper[1],
    "--pu-card": t.colors.paper[0],
    "--pu-card-border": t.colors.paper[5],
    "--pu-hairline": t.colors.paper[4],
    "--pu-count-bg": t.colors.paper[3],
    "--pu-count-ink": t.colors.paper[8],
  },
  dark: {
    "--pu-ground": t.colors.dark[8],
    "--pu-page": t.colors.dark[7],
    "--pu-card": t.colors.dark[6],
    "--pu-card-border": t.colors.dark[4],
    "--pu-hairline": t.colors.dark[4],
    "--pu-count-bg": t.colors.dark[4],
    "--pu-count-ink": t.colors.dark[0],
  },
});

/// The Mantine theme — the Oatmeal scheme: `olive` primary over the Tailwind palette, Inter (the light scheme's
/// surfaces and primary are overridden in `lightTheme.css`),
/// with a soft shadow + ring on inputs and prominent buttons.
export const theme = createTheme({
  fontFamily,
  /// Switches, checkboxes and radios show the arrow on hover, like the buttons beside them (as in a native app); only
  /// links show the hand (`AppShell.module.css`).
  cursorType: "default",
  headings: { fontFamily },
  primaryColor: "primary",
  /// Dark mode inverts the primary (Catalyst-style): a light oatmeal fill with dark text via
  /// `autoContrast`, instead of a mid-olive that reads muddy on the dark surfaces — see `oliveInverse`.
  primaryShade: 6,
  autoContrast: true,
  colors,
  /// Mantine's spacing scale plus one smaller step, `xxs`, for an icon beside its label — every gap and
  /// padding in the app is one of these tokens, never a raw number.
  spacing: { xxs: rem(4), xs: rem(10), sm: rem(12), md: rem(16), lg: rem(20), xl: rem(32) },
  /// Soft drop shadow for inputs (only `.input` uses xs); a light border carries the edge, so no ring.
  shadows: { xs: "0 1px 2px rgba(0, 0, 0, 0.04)" },
  components: {
    /// Regular-size buttons by default; screens can still opt into a smaller `size`. Filled
    /// buttons keep Mantine's solid primary fill (a "pop" raised shadow lives in `theme.module.css`);
    /// the soft same-hue look is `variant="light"`.
    Button: Button.extend({
      defaultProps: { size: "sm", radius: "md" },
      classNames: { root: classes.button },
    }),
    /// A filled icon button (the chat's send) gets the filled Button's raised look; other variants stay flat.
    ActionIcon: ActionIcon.extend({ classNames: { root: classes.button } }),
    /// Match ui.mantine.dev's navbar polish (rounded, weighted labels, muted icons) on the stock NavLink.
    NavLink: NavLink.extend({
      classNames: { root: classes.navLinkRoot, section: classes.navLinkSection },
    }),
    /// The mock's surfaces as variants (theme.module.css): `surface` is a card on the paper page; `link` is
    /// a surface that opens something as a whole, with a hover lift.
    Card: Card.extend({ classNames: { root: classes.surface } }),
    Paper: Paper.extend({ classNames: { root: classes.surface } }),
    /// Modals sit on the card surface, so the paper-themed controls inside them read as designed.
    Modal: Modal.extend({ classNames: { content: classes.modalSurface, header: classes.modalSurface } }),
    /// The mock's segmented control: a warm recessed track with a hairline and a card-coloured thumb with a soft
    /// edge, instead of Mantine's cool grey and pure white, which clash with the paper surfaces.
    SegmentedControl: SegmentedControl.extend({
      defaultProps: {
        bg: "light-dark(var(--mantine-color-paper-2), var(--mantine-color-dark-6))",
      },
      // The hairline is an inset shadow, not a border: Mantine places the thumb as if the track had no border, so a real
      // one shifts the thumb a pixel down and leaves less room under it than over it.
      styles: { root: { boxShadow: "inset 0 0 0 1px var(--pu-hairline)" } },
      vars: () => ({
        root: {
          "--sc-color": "light-dark(var(--mantine-color-paper-0), var(--mantine-color-dark-5))",
          "--sc-shadow": "0 1px 2px rgba(48, 51, 40, 0.12)",
        },
      }),
    }),
    /// Subtle shadow + ring on every input (TextInput/Select/NumberInput/… all build on Input).
    Input: Input.extend({
      classNames: { input: classes.input },
    }),
  },
});
