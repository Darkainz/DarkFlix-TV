---
name: "LiliWatch Android TV Design System"
description: "Cinematic dark-mode 10-foot UI design system for the LiliWatch Android TV anime video player."
---

## Overview

LiliWatch is a premium Android TV anime streaming application engineered for 16:9 (1920 × 1080) living-room viewing at a 10-foot distance. Its visual language combines Crunchyroll's anime-focused simplicity, Stremio's clean modularity, and Netflix's cinematic restraint—keeping the anime frame as the undisputed hero while providing crisp, predictable D-pad remote control navigation.

## Colors

The palette anchors on a deep cinematic black canvas (`#08090D`) and dark charcoal surfaces (`#141620`), accented by refined violet (`#7950F2`) for primary focus and active playback controls, and soft lavender (`#CDBDFF`) for secondary highlights and focus rings. Text pairs high-contrast off-white (`#F5F5F7`) with muted cool grey (`#A5A7B3`) for metadata.

- **Background (`#08090D`):** Fullscreen player backdrop and deep cinema framing.
- **Surface (`#141620`):** Settings drawer, modal overlays, and contextual action pills.
- **Primary (`#7950F2`):** Active Play/Pause treatment, seek progress fill, and primary D-pad focus indicator.
- **Secondary (`#CDBDFF`):** Soft lavender focus outlines, subtle active badges, and secondary highlights.
- **Main Text (`#F5F5F7`):** Primary titles, timestamps, and focused control labels.
- **Muted Grey (`#A5A7B3`):** Episode metadata, secondary labels, and unfocused icons.

```yaml
colors:
  background: "#08090D"
  on-background: "#F5F5F7"
  surface: "#141620"
  on-surface: "#F5F5F7"
  surface-container: "#191B25"
  on-surface-container: "#F5F5F7"
  surface-container-high: "#2E303B"
  on-surface-container-high: "#F5F5F7"
  on-surface-variant: "#A5A7B3"
  primary: "#7950F2"
  on-primary: "#FFFFFF"
  primary-container: "#360096"
  on-primary-container: "#E7DEFF"
  secondary: "#CDBDFF"
  on-secondary: "#1F0954"
  outline: "#8F909D"
  outline-variant: "#2E303B"
  error: "#B5242F"
  on-error: "#FFFFFF"
  error-container: "#410006"
  on-error-container: "#FFDAD8"
```

## Typography

Typography is tuned for 10-foot television legibility using **Red Hat Text** for headlines and episode titles, **Radio Canada Big** for UI labels and settings options, and **Red Hat Mono** with `tabular-nums` for playback timestamps and duration readouts. Every level above 32px includes a `-mobile` counterpart for token-validator compliance, though Android TV screens target the full 10-foot scale.

```yaml
typography:
  display-lg:
    fontFamily: "Red Hat Text"
    fontSize: 44px
    fontWeight: 700
    lineHeight: 52px
    letterSpacing: -0.5px
  display-lg-mobile:
    fontFamily: "Red Hat Text"
    fontSize: 32px
    fontWeight: 700
    lineHeight: 40px
    letterSpacing: -0.25px
  headline-lg:
    fontFamily: "Red Hat Text"
    fontSize: 36px
    fontWeight: 700
    lineHeight: 44px
    letterSpacing: -0.25px
  headline-lg-mobile:
    fontFamily: "Red Hat Text"
    fontSize: 28px
    fontWeight: 700
    lineHeight: 36px
    letterSpacing: 0px
  headline-md:
    fontFamily: "Red Hat Text"
    fontSize: 28px
    fontWeight: 600
    lineHeight: 36px
    letterSpacing: 0px
  title-lg:
    fontFamily: "Radio Canada Big"
    fontSize: 22px
    fontWeight: 600
    lineHeight: 28px
    letterSpacing: 0px
  title-md:
    fontFamily: "Radio Canada Big"
    fontSize: 18px
    fontWeight: 600
    lineHeight: 24px
    letterSpacing: 0.1px
  body-lg:
    fontFamily: "Radio Canada Big"
    fontSize: 18px
    fontWeight: 400
    lineHeight: 26px
    letterSpacing: 0.15px
  body-md:
    fontFamily: "Radio Canada Big"
    fontSize: 16px
    fontWeight: 400
    lineHeight: 22px
    letterSpacing: 0.15px
  label-lg:
    fontFamily: "Radio Canada Big"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 20px
    letterSpacing: 0.2px
  label-md:
    fontFamily: "Radio Canada Big"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 18px
    letterSpacing: 0.25px
  label-sm:
    fontFamily: "Radio Canada Big"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
    letterSpacing: 0.3px
  mono-md:
    fontFamily: "Red Hat Mono"
    fontSize: 16px
    fontWeight: 500
    lineHeight: 20px
    letterSpacing: 0.5px
```

## Layout & Spacing

Designed for a 1920 × 1080 (16:9) Android TV viewport with generous overscan-safe margins (`64px` horizontal, `48px` vertical). Controls sit exclusively in top and bottom edge scrims or a docked `420px` right-side settings drawer so the center of the anime frame remains unobstructed. An `8px` base grid governs all spacing.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 16px
  gutter-lg: 24px
  gutter-xl: 32px
  section: 48px
  tv-margin-x: 64px
  tv-margin-y: 48px
```

## Elevation & Depth

Depth is achieved through **tonal layering** and **restrained directional scrims** over the video canvas—never heavy drop shadows, neon glow blobs, or excessive glassmorphism. Top and bottom linear dark gradients (`#08090D` fading to transparent) ensure 10-foot text legibility without obscuring the artwork. Focused D-pad elements communicate elevation through a crisp `2px` soft lavender/violet ring and subtle scale (`1.04`).

## Shapes

Restrained, modern corner radii keep the interface sleek and understated without feeling bubbly or mobile-first.

```yaml
rounded:
  sm: 6px
  DEFAULT: 10px
  md: 12px
  lg: 16px
  xl: 20px
  full: 9999px
```

## Motion & Micro-interaction

Transitions are immediate and predictable for D-pad navigation. Focus shifts land in `100ms` so remote presses feel responsive, while the right-side settings drawer enters smoothly in `220ms` with a decelerating curve.

```yaml
motion:
  focus-shift:
    duration: 100ms
    delay: 0ms
    timingFunction: ease-out
  overlay-enter:
    duration: 220ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  overlay-exit:
    duration: 150ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

Copy is concise, scannable from 10 feet away, and free of filler. Titles use uppercase or title case as appropriate for anime series branding; action buttons use direct verbs or clear playback nouns (`Skip Intro`, `Skip Outro`, `Play Next Episode`, `Retry Playback`).

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Drawer** → `@components/drawer.html` — `drawer-left`
- **Loading** → `@components/loading.html` — `loading-linear`, `loading-linear-2`, `loading-circular`, `loading-circular-2`, `loading-meter`
- **Slider** → `@components/slider.html` — `slider-continuous`, `slider-discrete`, `slider-range`
- **Typography** → `@components/typography.html` — `typography-display`, `typography-body`, `typography-label`

## Do's and Don'ts

- **NEVER include subtitle controls** (no subtitle on/off toggle, no subtitle language selector, no subtitle appearance settings, no subtitle track list). LiliWatch plays MP4 sources with permanently burned-in hardcoded subtitles.
- **DO** keep the video frame as the primary visual element with subtle top/bottom dark gradient scrims when controls are visible.
- **DO** render unmistakable D-pad focus states (violet/lavender ring, subtle background shift, or restrained scale) on the active control.
- **DON'T** use excessive glassmorphism, purple-to-blue gradients, oversized icons, or cluttered dashboard cards.
