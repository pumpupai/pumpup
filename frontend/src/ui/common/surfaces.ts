/// The mock's surfaces as style-prop values — scheme-aware: the theme's `--pu-*` variables
/// (`cssVariablesResolver`), and the `sage` ramp.

/// A card's ground — the lightest paper shade (whole cards use the Card/Paper `surface` variant).
export const CARD_BG = "var(--pu-card)";

/// A divider inside a card.
export const HAIRLINE = "var(--pu-hairline)";

/// A document's sheet (a request's details and description, instructions): white, with the card's edge; where the
/// cards are white too (lightTheme.css), it takes a faint tint instead (`--pu-sheet`), so it still shows on the card.
export const SHEET_BG = "light-dark(var(--pu-sheet, var(--mantine-color-white)), var(--mantine-color-dark-7))";
export const SHEET_BORDER = "1px solid var(--pu-card-border)";
