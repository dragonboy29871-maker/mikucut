---
name: "MikuCut Design System"
description: "A dark-mode, Hatsune Miku-inspired visual identity blending pro-grade mobile video editing precision with modern Japanese rhythm-game UI craft."
---

## Overview

MikuCut pairs the precision of a multi-track mobile NLE (non-linear editor) with the electric, kinetic polish of Hatsune Miku and modern Japanese rhythm-game interfaces. Deep navy-charcoal surfaces keep video previews color-accurate and eye-friendly during long editing sessions, while signature Miku turquoise (`#39C5BB`), luminous aqua (`#5DE1D7`), and crisp geometric typography bring unmistakable personality to every button, playhead, waveform, and timeline clip.

The target audience is mobile video creators, AMV/MAD editors, and Vocaloid/rhythm-game enthusiasts on Android 10+ phones and tablets (including compact phones and Samsung Galaxy Tab A-sized tablets in both portrait and landscape). The UI avoids childish clutter or heavy blur effects that tax older GPUs, relying instead on crisp tonal layering, subtle aqua edge highlights, and tactile, custom-crafted controls.

## Colors

MikuCut uses an exclusively dark-mode palette anchored by deep navy-charcoal backgrounds and Hatsune Miku turquoise/cyan accents.

- **Primary & Primary Container:** Signature Miku Turquoise (`#39C5BB`) and Luminous Aqua (`#5DE1D7`) drive primary actions (Export, New Project, Play/Pause, active playhead, and selected clip rings).
- **Surfaces:** Deep navy-charcoal tiers (`#0B111E` background, `#111827` surface, `#161F33` container, `#1E2942` container-high, `#273554` container-highest) create clear depth without pure `#000000` halation.
- **Secondary & Tertiary:** Muted teal-slate (`#86B4AF`) supports secondary controls and inactive tool states; warm coral-magenta (`#FF6B9D`) is reserved strictly for audio/record markers, destructive actions, and keyframe/clip alerts.

```yaml
colors:
  primary: "#5DE1D7"
  on-primary: "#002B28"
  primary-container: "#39C5BB"
  on-primary-container: "#00201E"
  miku-turquoise: "#39C5BB"
  miku-cyan: "#00E5FF"
  miku-magenta: "#FF6B9D"
  secondary: "#A1CFCA"
  on-secondary: "#023734"
  secondary-container: "#1B3B3A"
  on-secondary-container: "#BDECE6"
  tertiary: "#FF9EBF"
  on-tertiary: "#4A0722"
  tertiary-container: "#5E1935"
  on-tertiary-container: "#FFD9E4"
  error: "#FFB4AB"
  on-error: "#690005"
  error-container: "#93000A"
  on-error-container: "#FFDAD6"
  background: "#0B111E"
  on-background: "#E2ECEB"
  surface: "#0E1525"
  surface-dim: "#090E1A"
  surface-bright: "#26334D"
  surface-container-lowest: "#080C17"
  surface-container-low: "#121A2B"
  surface-container: "#182238"
  surface-container-high: "#202C47"
  surface-container-highest: "#2A3959"
  on-surface: "#E2ECEB"
  surface-variant: "#26334D"
  on-surface-variant: "#A8BDBB"
  outline: "#5D7578"
  outline-variant: "#2A3959"
  inverse-surface: "#E2ECEB"
  inverse-on-surface: "#121A2B"
  inverse-primary: "#006A64"
  shadow: "#000000"
  scrim: "#000000"
```

## Typography

MikuCut uses a three-role font system: **Space Grotesk** for geometric, rhythm-game-inspired headlines and titles; **Ubuntu** for clean, legible Android UI labels and toolbars; and **Space Mono** with `tabular-nums` for frame-accurate timecodes, BPM/duration readouts, and export bitrates.

```yaml
typography:
  display-lg:
    fontFamily: "Space Grotesk"
    fontSize: 40px
    fontWeight: 700
    lineHeight: 44px
    letterSpacing: -0.5px
  display-lg-mobile:
    fontFamily: "Space Grotesk"
    fontSize: 28px
    fontWeight: 700
    lineHeight: 34px
    letterSpacing: -0.25px
  headline-lg:
    fontFamily: "Space Grotesk"
    fontSize: 24px
    fontWeight: 700
    lineHeight: 30px
    letterSpacing: -0.25px
  headline-md:
    fontFamily: "Space Grotesk"
    fontSize: 20px
    fontWeight: 600
    lineHeight: 26px
    letterSpacing: 0px
  title-lg:
    fontFamily: "Space Grotesk"
    fontSize: 18px
    fontWeight: 600
    lineHeight: 24px
    letterSpacing: 0px
  title-md:
    fontFamily: "Ubuntu"
    fontSize: 16px
    fontWeight: 500
    lineHeight: 22px
    letterSpacing: 0.1px
  body-lg:
    fontFamily: "Ubuntu"
    fontSize: 15px
    fontWeight: 400
    lineHeight: 22px
    letterSpacing: 0.1px
  body-md:
    fontFamily: "Ubuntu"
    fontSize: 13px
    fontWeight: 400
    lineHeight: 18px
    letterSpacing: 0.15px
  label-lg:
    fontFamily: "Ubuntu"
    fontSize: 14px
    fontWeight: 500
    lineHeight: 18px
    letterSpacing: 0.25px
  label-md:
    fontFamily: "Ubuntu"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
    letterSpacing: 0.3px
  label-sm:
    fontFamily: "Ubuntu"
    fontSize: 11px
    fontWeight: 500
    lineHeight: 14px
    letterSpacing: 0.4px
  mono-md:
    fontFamily: "Space Mono"
    fontSize: 13px
    fontWeight: 700
    lineHeight: 16px
    letterSpacing: 0.2px
  mono-sm:
    fontFamily: "Space Mono"
    fontSize: 11px
    fontWeight: 400
    lineHeight: 14px
    letterSpacing: 0.2px
```

## Layout & Spacing

MikuCut uses an adaptive **Fluid Grid** anchored on a strict `4px` / `8px` spacing scale. On phones (portrait), the editor stacks vertically: compact top utility bar → large 16:9 / 9:16 video preview → transport & playback bar → multi-track timeline → horizontal scrollable editing toolbar. On tablets (Samsung Galaxy Tab A and larger) and landscape phones, the layout switches to a split studio workspace: preview + transport on the left/top, inspector/tool controls docked cleanly, and a wide multi-track timeline spanning the lower half. Touch targets are minimum `44px × 44px` for all primary transport and timeline controls.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 12px
  gutter-lg: 16px
  gutter-xl: 24px
  section: 32px
  page-margin: 16px
```

## Elevation & Depth

Hierarchy is conveyed through **Tonal Layering** combined with **Crisp Low-Contrast Outlines** (`outline-variant` `#2A3959`) and subtle cyan active-state glows (`0 0 12px rgba(57, 197, 187, 0.35)`). Heavy real-time backdrop blurs (`backdrop-blur`) are avoided across scrolling timelines and toolbars to preserve 60fps performance on older Android phones and Galaxy Tab A-class hardware.

## Shapes

MikuCut blends soft, approachable Android ergonomics with sharp rhythm-game geometry: cards and modals use generous `16px` (`lg`) and `24px` (`xl`) radii, while timeline clips, transport pills, and tool buttons use `8px` (`DEFAULT`), `12px` (`md`), or `9999px` (`full`) pill silhouettes.

```yaml
rounded:
  sm: 4px
  DEFAULT: 8px
  md: 12px
  lg: 16px
  xl: 24px
  full: 9999px
```

## Motion & Micro-interaction

Interactions feel snappy and rhythm-accurate. Button presses, toggle switches, and tool selections resolve within `120ms` using `transform` and `opacity` only (`scale(0.96)` on active press). Sheet drawers and modal panels enter over `240ms` with an ease-out deceleration curve. Continuous looping animations are avoided except for active playback indicators or export progress bars, honoring `prefers-reduced-motion`.

```yaml
motion:
  state-change:
    duration: 120ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-enter:
    duration: 240ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-exit:
    duration: 160ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

- **Tone of voice:** Crisp, encouraging, studio-confident. No filler or jargon.
- **Capitalisation:** Sentence case for helper copy and empty states; Title Case for tool names (`Trim`, `Split`, `Keyframes`, `Background Removal`) and primary CTAs (`New Project`, `Export Video`).
- **Button and action labels:** Short verb-first or tool-named labels (`Export`, `Add Track`, `Split Clip`, `Import Media`).
- **Numbers & timecodes:** Always `Space Mono` with `tabular-nums`, formatted `MM:SS.ff` (e.g. `00:14.22`) for timeline positions and `1080p • 60 FPS` for export specs.

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Slider** → `@components/slider.html` — `slider-continuous`, `slider-discrete`, `slider-range`
- **Toggle** → `@components/toggle.html` — `toggle-standard`, `toggle-label`, `toggle-description`
- **Typography** → `@components/typography.html` — `typography-display`, `typography-body`, `typography-label`
