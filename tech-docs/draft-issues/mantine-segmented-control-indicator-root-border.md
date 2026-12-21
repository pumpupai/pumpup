## SegmentedControl: the indicator is offset by the root's border width

### Problem

When the `SegmentedControl` root has a border (for example `bd="1px solid …"` or a theme border), the indicator is placed as if the root had none. It lands one border-width lower (and further right) than the active control, so the gap above the thumb is larger than the gap below it.

Measured with Mantine 9, a 1px root border and the default `4px` padding: the active control spans 25.8–53.5px, the indicator 26.8–54.8px. That leaves 5.9px of track above the thumb and 3.6px below it.

### Repro

```tsx
<SegmentedControl bd="1px solid gray" data={["One", "Two"]} />
```

Select "Two" and compare the track visible above and below the thumb.

### Proposal

Measure the indicator's offset from the root's padding box (subtract `clientTop` / `clientLeft`, or the computed border widths) instead of its border box, so a bordered root keeps the thumb centred on the active control.

### Our workaround

We draw the hairline as `box-shadow: inset 0 0 0 1px …` on the root instead of a border, so it takes no space and the indicator lines up.

(issue generated with AI assistance)
