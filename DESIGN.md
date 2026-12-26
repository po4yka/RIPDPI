---
version: alpha
name: RIPDPI
description: Calm Material 3 Android VPN utility UI on a low-chroma neutral seed scheme, with compact operator tooling, explicit state visibility, and restrained semantic status color.
colors:
  primary: "#575F6B"
  background: "#FBF9FA"
  foreground: "#1B1B1D"
  card: "#FBF9FA"
  cardForeground: "#1B1B1D"
  muted: "#EAE7E9"
  mutedForeground: "#474748"
  accent: "#DFE2EB"
  accentForeground: "#42474E"
  border: "#C8C6C7"
  cardBorder: "#C8C6C7"
  inputBackground: "#E4E2E3"
  success: "#047857"
  warning: "#B45309"
  warningForeground: "#FFFFFF"
  warningContainer: "#FFF7ED"
  warningContainerForeground: "#1A1A1A"
  destructive: "#BA1A1A"
  destructiveForeground: "#FFFFFF"
  destructiveContainer: "#FFDAD6"
  destructiveContainerForeground: "#93000A"
  info: "#1D4ED8"
  infoForeground: "#FFFFFF"
  infoContainer: "#EFF6FF"
  infoContainerForeground: "#1E3A8A"
  restricted: "#6B7280"
  restrictedForeground: "#FFFFFF"
  restrictedContainer: "#F3F4F6"
  restrictedContainerForeground: "#374151"
  signal: "#0E7490"
  tonalCardBorder: "#00000000"
  primaryAction: "#1B1B1D"
  primaryActionForeground: "#FBF9FA"
  divider: "#C8C6C7"
  hairline: "#777778"
  outline: "#777778"
  outlineVariant: "#C8C6C7"
  scrim: "#000000"
typography:
  screenTitle:
    fontFamily: Geist Sans
    fontSize: 24px
    fontWeight: 500
    lineHeight: 32px
  appBarTitle:
    fontFamily: Geist Sans
    fontSize: 22px
    fontWeight: 500
    lineHeight: 28px
  cardTitle:
    fontFamily: Geist Sans
    fontSize: 18px
    fontWeight: 500
    lineHeight: 24px
  sheetTitle:
    fontFamily: Geist Sans
    fontSize: 22px
    fontWeight: 500
    lineHeight: 28px
  sectionTitle:
    fontFamily: Geist Sans
    fontSize: 14px
    fontWeight: 500
    lineHeight: 20px
    letterSpacing: 0.72px
  introAction:
    fontFamily: Geist Sans
    fontSize: 14px
    fontWeight: 400
    lineHeight: 21px
  introTitle:
    fontFamily: Geist Sans
    fontSize: 24px
    fontWeight: 500
    lineHeight: 32px
  introBody:
    fontFamily: Geist Sans
    fontSize: 16px
    fontWeight: 400
    lineHeight: 24px
  screenTitleEmphasis:
    fontFamily: Geist Sans
    fontSize: 24px
    fontWeight: 700
    lineHeight: 32px
  body:
    fontFamily: Geist Sans
    fontSize: 16px
    fontWeight: 400
    lineHeight: 24px
  bodyEmphasis:
    fontFamily: Geist Sans
    fontSize: 16px
    fontWeight: 500
    lineHeight: 24px
  bodyEmphasisBold:
    fontFamily: Geist Sans
    fontSize: 16px
    fontWeight: 700
    lineHeight: 24px
  secondaryBody:
    fontFamily: Geist Sans
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
  caption:
    fontFamily: Geist Sans
    fontSize: 12px
    fontWeight: 400
    lineHeight: 16px
  smallLabel:
    fontFamily: Geist Sans
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
  button:
    fontFamily: Geist Sans
    fontSize: 16px
    fontWeight: 500
    lineHeight: 24px
  navLabel:
    fontFamily: Geist Sans
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
  monoValue:
    fontFamily: Geist Mono
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
  monoConfig:
    fontFamily: Geist Mono
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
  monoInline:
    fontFamily: Geist Mono
    fontSize: 13px
    fontWeight: 400
    lineHeight: 20px
  monoLog:
    fontFamily: Geist Mono
    fontSize: 12px
    fontWeight: 400
    lineHeight: 20px
  monoSmall:
    fontFamily: Geist Mono
    fontSize: 12px
    fontWeight: 400
    lineHeight: 16px
  heroValue:
    fontFamily: Geist Mono
    fontSize: 32px
    fontWeight: 500
    lineHeight: 40px
  readoutValue:
    fontFamily: Geist Mono
    fontSize: 20px
    fontWeight: 500
    lineHeight: 28px
  brandStatus:
    fontFamily: Geist Mono
    fontSize: 13px
    fontWeight: 500
    lineHeight: 18px
rounded:
  xs: 4px
  sm: 8px
  md: 10px
  lg: 12px
  xl: 16px
  xxl: 28px
  xxxl: 48px
  full: 999px
spacing:
  xs: 4px
  sm: 8px
  md: 12px
  lg: 16px
  xl: 24px
  xxl: 32px
  xxxl: 48px
  section: 64px
  page: 96px
  screen: 128px
components:
  screenCanvas:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    padding: "{spacing.lg}"
  modalScrim:
    backgroundColor: "{colors.scrim}"
    size: 48px
  screenTitlePanel:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.screenTitle}"
    padding: "{spacing.lg}"
  screenTitleEmphasisPanel:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.screenTitleEmphasis}"
    padding: "{spacing.lg}"
  sheetHeader:
    backgroundColor: "{colors.card}"
    textColor: "{colors.cardForeground}"
    typography: "{typography.sheetTitle}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  sectionLabel:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.sectionTitle}"
    padding: "{spacing.sm}"
  introHero:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.introTitle}"
    padding: "{spacing.xl}"
  introActionBar:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.introAction}"
    padding: "{spacing.md}"
  introBodyCopy:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.introBody}"
    padding: "{spacing.md}"
  textBody:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.body}"
    padding: "{spacing.sm}"
  textBodyEmphasis:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.bodyEmphasis}"
    padding: "{spacing.sm}"
  textBodyStrong:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.bodyEmphasisBold}"
    padding: "{spacing.sm}"
  textSecondary:
    backgroundColor: "{colors.background}"
    textColor: "{colors.mutedForeground}"
    typography: "{typography.secondaryBody}"
    padding: "{spacing.sm}"
  textCaption:
    backgroundColor: "{colors.background}"
    textColor: "{colors.mutedForeground}"
    typography: "{typography.caption}"
    padding: "{spacing.xs}"
  textSmallLabel:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.smallLabel}"
    padding: "{spacing.xs}"
  navItem:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.navLabel}"
    padding: "{spacing.sm}"
  inlineCode:
    backgroundColor: "{colors.muted}"
    textColor: "{colors.foreground}"
    typography: "{typography.monoInline}"
    rounded: "{rounded.sm}"
    padding: "{spacing.sm}"
  logRow:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.monoLog}"
    padding: "{spacing.sm}"
  denseTelemetry:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.monoSmall}"
    padding: "{spacing.xs}"
  statusLabel:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.brandStatus}"
    padding: "{spacing.xs}"
  buttonPrimary:
    backgroundColor: "{colors.primaryAction}"
    textColor: "{colors.primaryActionForeground}"
    typography: "{typography.button}"
    rounded: "{rounded.xl}"
    height: 48px
    padding: "{spacing.xl}"
  buttonSecondary:
    backgroundColor: "{colors.muted}"
    textColor: "{colors.foreground}"
    typography: "{typography.button}"
    rounded: "{rounded.xl}"
    height: 48px
    padding: "{spacing.xl}"
  buttonOutline:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.button}"
    rounded: "{rounded.xl}"
    height: 48px
    padding: "{spacing.xl}"
  buttonGhostDisabled:
    backgroundColor: "{colors.background}"
    textColor: "{colors.mutedForeground}"
    typography: "{typography.button}"
    rounded: "{rounded.xl}"
    height: 48px
    padding: "{spacing.xl}"
  buttonDestructive:
    backgroundColor: "{colors.destructive}"
    textColor: "{colors.destructiveForeground}"
    typography: "{typography.button}"
    rounded: "{rounded.xl}"
    height: 48px
    padding: "{spacing.xl}"
  iconButtonGhost:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    rounded: "{rounded.full}"
    size: 48px
  chipDefault:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.bodyEmphasis}"
    rounded: "{rounded.lg}"
    padding: "{spacing.md}"
  chipSelected:
    backgroundColor: "{colors.foreground}"
    textColor: "{colors.background}"
    typography: "{typography.bodyEmphasis}"
    rounded: "{rounded.lg}"
    padding: "{spacing.md}"
  textFieldDefault:
    backgroundColor: "{colors.inputBackground}"
    textColor: "{colors.foreground}"
    typography: "{typography.monoValue}"
    rounded: "{rounded.xl}"
    height: 48px
    padding: "{spacing.lg}"
  textFieldConfig:
    backgroundColor: "{colors.inputBackground}"
    textColor: "{colors.foreground}"
    typography: "{typography.monoConfig}"
    rounded: "{rounded.xl}"
    height: 96px
    padding: "{spacing.lg}"
  textFieldError:
    backgroundColor: "{colors.inputBackground}"
    textColor: "{colors.foreground}"
    typography: "{typography.monoValue}"
    rounded: "{rounded.xl}"
    height: 48px
    padding: "{spacing.lg}"
  cardOutlined:
    backgroundColor: "{colors.card}"
    textColor: "{colors.cardForeground}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  cardTonal:
    backgroundColor: "#F0EDEE"
    textColor: "{colors.foreground}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  cardElevated:
    backgroundColor: "{colors.card}"
    textColor: "{colors.cardForeground}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  routeProfileCard:
    backgroundColor: "{colors.card}"
    textColor: "{colors.cardForeground}"
    typography: "{typography.body}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  routeCapabilityPill:
    backgroundColor: "{colors.muted}"
    textColor: "{colors.foreground}"
    typography: "{typography.smallLabel}"
    rounded: "{rounded.full}"
    padding: "{spacing.sm}"
  routeStackDiagram:
    backgroundColor: "{colors.muted}"
    textColor: "{colors.foreground}"
    typography: "{typography.monoSmall}"
    rounded: "{rounded.lg}"
    padding: "{spacing.md}"
  routeOpportunityPanel:
    backgroundColor: "{colors.card}"
    textColor: "{colors.cardForeground}"
    typography: "{typography.body}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  settingsRow:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.body}"
    rounded: "{rounded.lg}"
    height: 52px
    padding: "{spacing.lg}"
  settingsRowSelected:
    backgroundColor: "{colors.accent}"
    textColor: "{colors.foreground}"
    typography: "{typography.bodyEmphasis}"
    rounded: "{rounded.lg}"
    height: 68px
    padding: "{spacing.lg}"
  topAppBar:
    backgroundColor: "{colors.background}"
    textColor: "{colors.foreground}"
    typography: "{typography.appBarTitle}"
    height: 56px
    padding: "{spacing.lg}"
  warningBadge:
    backgroundColor: "{colors.warning}"
    textColor: "{colors.warningForeground}"
    typography: "{typography.brandStatus}"
    rounded: "{rounded.full}"
    padding: "{spacing.sm}"
  successBadge:
    backgroundColor: "{colors.success}"
    textColor: "{colors.background}"
    typography: "{typography.brandStatus}"
    rounded: "{rounded.full}"
    padding: "{spacing.sm}"
  warningBanner:
    backgroundColor: "{colors.warningContainer}"
    textColor: "{colors.warningContainerForeground}"
    typography: "{typography.body}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  destructiveBanner:
    backgroundColor: "{colors.destructiveContainer}"
    textColor: "{colors.destructiveContainerForeground}"
    typography: "{typography.body}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  infoBadge:
    backgroundColor: "{colors.info}"
    textColor: "{colors.infoForeground}"
    typography: "{typography.brandStatus}"
    rounded: "{rounded.full}"
    padding: "{spacing.sm}"
  infoBanner:
    backgroundColor: "{colors.infoContainer}"
    textColor: "{colors.infoContainerForeground}"
    typography: "{typography.body}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  restrictedBadge:
    backgroundColor: "{colors.restricted}"
    textColor: "{colors.restrictedForeground}"
    typography: "{typography.brandStatus}"
    rounded: "{rounded.full}"
    padding: "{spacing.sm}"
  restrictedBanner:
    backgroundColor: "{colors.restrictedContainer}"
    textColor: "{colors.restrictedContainerForeground}"
    typography: "{typography.body}"
    rounded: "{rounded.xl}"
    padding: "{spacing.lg}"
  dividerRule:
    backgroundColor: "{colors.divider}"
    height: 1px
    width: 48px
  borderRule:
    backgroundColor: "{colors.border}"
    height: 1px
    width: 48px
  cardBorderRule:
    backgroundColor: "{colors.cardBorder}"
    height: 1px
    width: 48px
  outlineRule:
    backgroundColor: "{colors.outline}"
    height: 2px
    width: 48px
  outlineVariantRule:
    backgroundColor: "{colors.outlineVariant}"
    height: 1px
    width: 48px
  hairlineRule:
    backgroundColor: "{colors.hairline}"
    height: 1px
    width: 48px
---

# RIPDPI Design

## Overview

RIPDPI is an operator-facing Android utility, not a lifestyle product. The interface should feel quiet, deliberate, and technically trustworthy. The visual language is Material 3 on a low-chroma neutral seed: dense information, strong contrast, stable geometry, and narrow use of semantic status color only when the state itself matters.

The YAML tokens above describe the default light-theme baseline at standard contrast that agents can reuse across tools. The Compose implementation selects one of six generated Material 3 schemes (light and dark at standard, medium, and high contrast) and derives these roles from it; those rules are part of the design contract and are described in the prose below.

### Product principle

The standard is Linear's website or Apple Notes: a simple purpose, a simple architecture, a simple design, and a simple implementation. This principle comes before every other rule in this file.

Three people open every screen: the user (UX), the developer who reads its code (DX), and the agent that edits it next (AX). Serve all three. A screen that looks clean but hides its logic in a one-off layout robs the developer and the agent; a tidy component tree that confuses the user robs the user.

The layout carries the meaning, not the words around it:

- Cut taglines, helper text, and secondary labels.
- Remove any label that only exists to explain the layout. If a screen needs a caption to make sense, the screen is broken: fix its hierarchy, grouping, order, or control choice, then delete the caption.
- Explain a technical parameter on demand: an info button by its label opens a sheet with its purpose and format (`ParameterHelp`). Do not put that text on the screen.
- Do not add a subtitle that repeats its title, a description that repeats its control label, or a section header above a single item.

Text that stays because no layout can carry it:

- the content itself: titles, control labels, values, and data
- live state: status, progress, and the reason a control is disabled
- errors and validation feedback
- the consequence of a destructive or irreversible action
- required disclosures: VPN, privacy, permission, and legal text
- accessibility names: content descriptions and semantic labels; removing visible text never removes the accessible name

For DX and AX, a simple screen uses the shared scaffolds and components in [Components](#components), keeps one owner for each piece of state, and reads top to bottom in the same order the user sees it.

## Colors

Core UI uses the Material 3 color roles of a scheme generated with Google material-color-utilities (`SchemeNeutral`, seed `#36414F`, 2021 spec). `app/src/main/kotlin/com/poyka/ripdpi/ui/theme/RipDpiColorSchemes.kt` holds the generated values; regenerate them with the same tool instead of editing single colors. The RDS role names map onto Material roles:

- `background`, `card`, and `muted` define the page, card, and secondary-surface hierarchy.
- `foreground`, `cardForeground`, and `mutedForeground` define the text hierarchy.
- `primary` is the Material `primary` role, a calm slate. Filled Primary buttons do not use it: the Primary button is neutral ink, the `primaryAction` container with the `primaryActionForeground` label, so it is the strongest control on the page. In dark theme the container is full white so it stays clearly stronger than tonal fills and the selected chip. A disabled or loading Primary uses `border` with `mutedForeground`, which stays visibly different in both themes.
- `background` is `surface`, `card` is `surface` (an outlined card bordered by `cardBorder`), `muted` is `surfaceContainerHigh`, `inputBackground` is `surfaceContainerHighest`, and `border`, `cardBorder`, and `divider` are `outlineVariant`.
- `accent` and `accentForeground` are for selected status cards or emphasized neutral surfaces, not for playful branding. `accent` is `secondaryContainer` and `accentForeground` is `onSecondaryContainer`: content on an accent container always uses `accentForeground`, never `foreground`, which falls to 1.8:1 at high contrast.
- `border`, `cardBorder`, `divider`, `hairline`, `outline`, and `outlineVariant` encode structure and focus.

Status color is intentionally scarce and semantic:

- `success` means connected, healthy, or passed.
- `warning` and `warningContainer` mean degraded or cautionary state.
- `destructive` and `destructiveContainer` mean dangerous, failed, reset, or disconnect.
- `info` and `infoContainer` mean explanatory state or guidance.
- `restricted` and `restrictedContainer` mean limited capability or unavailable mode.

`signal` is the one identity color: cyan, a hue that no status tone uses. It marks a live or connecting path, and only the Status link tile, the strategy scheme of a live session, and the first-launch signal line use it. It is not a status tone, so a warning keeps `warning` and a failure keeps `destructive`. Its fixed values hold at least 4.5:1 against the page at every contrast level, and it never carries state alone. With dynamic color on, `signal` is the Material `primary` role, and the wallpaper scheme decides its contrast.

Dark mode preserves the same role mapping instead of inventing a separate visual identity. Contrast levels select the matching generated scheme, which strengthens text, outline, and container relationships without making the app visually loud. `destructive` roles come from the Material `error` roles; `success`, `warning`, `info`, and `restricted` are fixed semantic hues outside the Material scheme, but their tone colors follow the contrast level: Medium and High darken them in light and lighten them in dark, so a tone holds at least 4.5:1 against the page at every level and at least 7:1 at High. `RipDpiRoleContrastTest` checks every surface, banner, actuator, and route role in light, dark, medium, and high.

Dynamic color is an opt-in Settings switch on Android 12 and later, off by default. When it is on, Material roles come from the system wallpaper scheme and the RDS roles derive from it; the fixed semantic status roles do not change.

## Typography

Typography uses bundled Geist families only:

- `Geist Sans` for general UI, titles, and labels.
- `Geist Mono` for telemetry, configuration, values, logs, and protocol-oriented strings.

Primary content uses a readable mobile scale: `body` and its emphasis variants are `16sp/24sp`; supporting text uses `secondaryBody` at `14sp/20sp`. `cardTitle` is `18sp/24sp` for mode and profile names. Reserve `caption` at `12sp/16sp` for metadata, never for text that explains the layout. Use these semantic roles instead of shrinking text to fit a control. The portable YAML expresses text sizes in px; Android implements them in sp and respects system font scale.

Material `Typography` defines all fifteen baseline styles and all fifteen emphasized styles in Geist Sans. Display and headline styles use the Material 3 sizes; the other baseline styles map to the RDS roles above. Emphasized styles step up one weight (Normal to Medium, Medium to Bold), because the bundled Geist family ships Normal, Medium, and Bold.

Reserved usage matters:

- The `ripdpi_wordmark` drawable (pixel outlines, 36dp high) is for the About app card only. Do not use it on task screens.
- `brandStatus` is for compact status badges and telemetry labels.
- `sectionTitle` is for section grouping labels, not for body emphasis.
- `monoValue`, `monoConfig`, `monoInline`, `monoLog`, and `monoSmall` are operator-facing monospace roles.
- `heroValue` (`32sp/40sp`) is for the Status session clock only. `readoutValue` (`20sp/28sp`) is for a measured value shown under its label.

## Layout

Use 4–8dp inside a control, 12–24dp between related items and 32–48dp between groups.
Reserve 64–128dp for major page breaks. Keep the label closer to its field than to the previous field.
Use space before a tonal surface or a divider. Keep the contrast edge on cards at higher contrast.

| Window width | Columns | Margin | Gutter | Card inset | Group / section gap |
|---|---:|---:|---:|---:|---:|
| Compact, below 600dp | 4 | 16 | 16 | 16 | 16 / 32 |
| Medium, 600–839dp | 8 | 24 | 24 | 24 | 24 / 48 |
| Expanded and wider, from 840dp | 12 | 32 | 24 | 24 | 24 / 48 |

All dimensions are in dp. A single column uses the full available span up to its width limit.
Center pages at up to 1200dp, reading columns at 720dp including margins, and forms and dialogs at 560dp.
Home and the mode editor allocate five columns to supporting content up to 360dp. Stack the panes
when the available width after navigation and the font scale leave too little space.
Settings, History, Logs and Diagnostics use a five-column list beside the detail when both fit.
Keep the primary action aligned with the form and the toolbar aligned with its content.

## Elevation & Depth

RIPDPI uses depth conservatively:

- One card rule: `surfaceContainer` tonal steps group content, an outline marks only interactive or selected cards, and a shadow marks only hero or selected cards.
- Grouping uses the tonal card (`surfaceContainer`, no shadow, and no outline at standard contrast; at medium and high contrast it gets an `outlineVariant` edge through `tonalCardBorder`, because the fill alone is about 1.05:1 against the page). A tonal card nested in a tonal card steps one container up (`surfaceContainerHigh`).
- Interactive cards use the outlined card. Selected or focused cards use the selected card.
- The elevated card is the hero role, for the top summary of a screen. Ordinary content never uses it.
- Decorative floating chrome is out of scope.
- Card roles draw their shadow directly, not through Material card elevation, so the shadow stays the same while a card is pressed or focused and a surface-colored card gets no tonal tint.
- Scrims should feel functional and calm, never cinematic.

## Surface Roles

Shared containers use named surface roles instead of one-off container and border recipes:

- Panel roles: standard card, tonal card, elevated card, selected card.
- Modal roles: dialog and bottom sheet.
- Feedback roles: banner and snackbar.
- Chrome roles: dropdown menu, bottom bar, bottom-bar indicator, and switch thumb.
- Icon-badge roles: neutral dialog badge, destructive dialog badge, and bottom-sheet badge.

Role rules:

- `TonalCard` groups ordinary content. `Card` (outlined) is for interactive cards. `ElevatedCard` is for hero use only.
- `SelectedCard` is for explicit picked-state surfaces such as preset selection.
- Dialog and bottom-sheet surfaces may currently look aligned, but they are distinct roles and should stay named separately.
- Shared containers should resolve these roles from the theme surface-token layer instead of rebuilding container, border, content, or elevation inline.

## Shapes

Corners are rounded but restrained. Material `Shapes` covers the full Material 3 corner scale (4, 8, 12, 16, 20, 28, 32, and 48dp) and reuses the RDS radii:

- `xs`, `sm`, and `md` are for compact controls, small clusters, and subtle shape changes.
- `lg` and `xl` are the default radii for chips, rows, buttons, cards, and fields.
- `xxl`, `xxxl`, and `full` are for pills, hero surfaces, and circular controls where the shape communicates function.

The shape language should feel precise and engineered, not soft or playful.

## Components

The primary reusable components are:

- Actions: `RipDpiButton`, `RipDpiIconButton`, `RipDpiChip`
- Connection: `RipDpiConnectionActuator`
- Secure Routes: `RipDpiRouteProfileCard`, `RipDpiRouteCapabilityPill`, `RipDpiRouteStackDiagram`, `RipDpiRouteOpportunityPanel`
- Inputs: `RipDpiTextField`, `RipDpiConfigTextField`, `RipDpiDropdown`, `RipDpiSwitch`
- Containers: `RipDpiCard`, `PresetCard`, `SettingsRow`, `RipDpiDialog`, `RipDpiBottomSheet`, `RipDpiSnackbar`, `WarningBanner`
- Navigation: `RipDpiTopAppBar`, bottom navigation, `SettingsCategoryHeader`. Every screen uses the Material top app bar through `RipDpiTopAppBar`, except Status, which keeps a compact brand line (`StatusTopBar`) as the documented exception: the app name in `sectionTitle` and `mutedForeground` on one 48dp row, with no actions.
- Signal: `RipDpiLinkTile`, the Status hero figure that shows the state of a path; `RipDpiSignalField`, the line of the first launch
- Indicators: `StatusIndicator`, `LogRow`, `StageProgressIndicator`, `AnalysisProgressIndicator`, `RipDpiPageIndicators`
- Scaffolds: `RipDpiContentScreenScaffold`, `RipDpiSettingsScaffold`, `RipDpiDashboardScaffold`, `RipDpiIntroScaffold`

Component behavior rules:

- Primary buttons use `foreground` on `background` and keep a `48dp` minimum height.
- Secondary buttons use tonal neutral treatment instead of accent color.
- Ghost and outline actions stay visually light, but their disabled state must still be legible.
- Text fields and dropdowns use filled muted surfaces, not raw outlined-only treatment. Their idle boundary and the outline button boundary use the `outline` role, which holds 3:1; field text uses `foreground` in every state, including error, which shows in the border, trailing icon and supporting text only, and a disabled outline button uses `onSurface` at 12%. `Hidden` and `RevealLastTyped` render a secure field that offers no copy or cut and no keyboard learning, and a read-only secure field rejects edits. `Visible` renders a plain, readable, copyable field, so a revealed secret stays readable to a screen reader; Compose has no incognito keyboard flag, so a field that must stay out of suggestions asks for a URI keyboard without autocorrect.
- Settings rows use `body` for the title. A row has a `secondaryBody` description only when it shows a value or state; a description that repeats the title or explains the control is cut. Text values appear in the main text column and can wrap. Switches and chevrons use only their required width. Rows grow with content and clearly communicate selected, navigable, and toggle states.
- Diagnostics sections use a horizontal, scrollable Material 3 tab row at all font scales. Tabs retain selection semantics, localized labels, and section callbacks. Large font does not create a fixed vertical selector above the results.
- `RipDpiConnectionActuator` is the Status primary connection primitive and the screen's hero, on the elevated card: a state headline with a per-state symbol, neutral route and path labels, the session clock while a session is live, the link tile, the bypass strategy row, one connect or disconnect button, and the issue detail with its Diagnose and View log actions.
- `RipDpiLinkTile` shows the path as a plug and a socket, in filled tonal shapes with no outline and no shadow. The tile is 80dp high. It is an outlined `card` surface, or the warning or destructive container. The plug takes `primaryAction`, mixed a little toward `card` so that it does not outweigh the headline. The socket and the jacket of the cable take the tone between the plug and the tile that has the same contrast to both, so the three stay at least 3:1 apart at every contrast level. The cable is a solid tube in a lighter mix of that tone. The plug has a nose with one contact for each stage, which the seated plug hides, a latch lever, a collar, a body with a grip, and a boot that narrows to the cable. The socket has a base, a rim around its port, and a gland where the device cable goes in. A round lamp that is on has a glint. With no session the plug lies out of the socket, lower and turned; a plug that comes out falls, bounces once, and rocks. The cable behind the plug is a chain of points that hangs under its weight: it swings when the plug moves and then comes to rest, and more of it hangs behind a loose plug. A faster plug hits the socket harder, and a plug that a finger lets go keeps the speed of the finger. The socket has one lamp for each of the Network, DNS, Handshake, Tunnel, and Route stages. A lamp is `signal` when its stage is complete, `warning` with four points for a warning, and `destructive` as a cross for a failure, so the stage does not depend on color alone. The app reports no stage progress during a connection attempt, so the plug then waits at the socket and presses on it slowly, the lamps breathe one after the other, and one probe packet at a time leaves the plug; the plug can go in one contact for each completed stage when a state reports them. A failure leaves the plug at the socket and lights only the lamp of the stage that it names; a failure that names no stage lights none. A paused session holds the plug at the latch with dim lamps. Lamps change one after the other: they come on from the device end and go off from the network end, and a lamp that comes on swells for a moment. When the plug seats, a ring spreads from the socket and the `signal` tint of a live cable spreads from the socket to both ends; the lamps tint the top of the socket by one step. While the session is live, sent packets travel in the upper lane of the cable and received packets in the lower lane, each 4dp wide with a bright head and a tail that fades. Packets come in bursts, a busy lane has longer packets and longer bursts, and each lane shows a stream as strong as its measured traffic; with no traffic one keep-alive packet passes at a long interval. The tile is decoration and has no semantics; the headline symbol and text always name the state.
- `RipDpiSignalField` is the line of the first launch. It draws one straight line from the device to the network, and the packets that travel on it show the path state. The line is flat, faint, and faded out at both ends when there is no path. One packet travels on it while connecting. Packets travel on it when connected, as many as the measured traffic; with no traffic one keep-alive packet passes every few seconds. For a warning some packets fade out on the way. For a failure the line stops at the failed stage and carries no packets. Under packets the line is a track at reduced opacity, and the packets carry the color. A packet is a flat rounded block, the shape that the strategy panel scene uses. The line has no glow. It draws on a `Canvas` on every API level. The headline symbol and text always name the state as well. Network, DNS, Handshake, Tunnel, and Route stages name a warning or fault; they are not drawn as a track.
- Secure Route components describe any user-engageable protected path. Transport labels identify local VPN, local proxy, relay, WARP, or future provider VPN paths; capability pills identify VPN privacy, DNS protection, anti-DPI, relay, split/full tunnel, and traffic modification without making low-level techniques the product identity.
- Warning and remediation surfaces use semantic containers, not full-saturation fills by default.
- Monospace treatments belong in diagnostic or configuration contexts, not in general navigation chrome.
- Facade components built on Material 3 take pressed, focused, disabled, and selected visuals from Material and map RDS roles into its color objects (for example `ripDpiButtonColors`). States Material does not model (banner tone, actuator, route availability) resolve from the first-class state-token layer instead of rebuilding those palettes inline.
- Shared panels, modals, menus, and navigation chrome should resolve their structure from first-class surface roles.

## Do's and Don'ts

Do:

- keep the default UI calm and low-chroma
- use semantic status color sparingly and intentionally
- reuse shared tokens before introducing local values
- preserve stable hierarchy in light, dark, and high-contrast modes
- favor dense, calm information presentation over decorative flourish
- keep state changes visible even when color is reduced
- fix the layout when a screen seems to need explanation

Don't:

- add taglines, helper text, secondary labels, or captions that explain the layout

- turn the app into a gradient-heavy consumer dashboard
- use bright accent color for routine actions
- hardcode one-off colors, spacing, shapes, or icon styles in screens
- use branding typography outside the reserved home-brand surface
- rely on color alone to communicate warning, selection, or disabled state
- expand forms or settings flows to full-width panels on large screens

## Accessibility

Accessibility is a design requirement, not an afterthought:

- Interactive elements must expose a semantic hit area of at least `48dp`.
- Buttons, icon buttons, inputs, switches, chips, and selectable cards must keep visible disabled, focused, pressed, loading, and error states where applicable.
- Buttons, icon buttons and text actions draw a 2dp keyboard focus ring in ink or paper, whichever holds 3:1 against the container (`ripDpiFocusRing`); a text action draws it 4dp outside its bounds so it clears the label. Ripple state layers alone do not meet 3:1.
- Icon-only buttons require a content description.
- `RipDpiDropdown`, `RipDpiTextField`, and `RipDpiSwitch` must surface labels and errors semantically. The dropdown is one merged node: the label as its description, the selected value as its state, the error, the dropdown role, and expand or collapse actions.
- Secondary text roles must remain readable in both light and dark themes.
- Selectable surfaces such as `PresetCard` must expose selection state semantically, not only visually.
- Large font scale must not clip primary actions, titles, or onboarding content.
- A button height is a minimum. Let its complete label wrap and its container grow.
- Choice chips use content-driven width and height. Wrap the group instead of forcing equal columns.
- Place long localized facts and status badges on separate lines when they compete with a title. Diagnostic session, probe, and event rows reserve whole-word width before placing metadata beside their content. Report confidence, winner, and candidate headers use the same width rule. Full candidate titles and probe targets can wrap.
- Navigation follows the window width class: a bar on compact windows, a collapsed rail on medium and expanded windows, and an expanded rail (label beside icon) on large and extra-large windows. Medium and expanded windows also use the expanded rail at 1.2x font scale and above, so labels stay on one line. At 1.5x font scale and above, the bar shows one row of icons without visible labels; each icon keeps its label as its accessible name. Preserve destination order, selection, focus, and all actions.
- Use scrollable Material 3 tabs for peer sections. Do not shrink their text to fit.
- Keep graph labels readable. Scroll a large diagram instead of scaling its text below the chosen type size.
- Give large app-bar titles the full content width and as many lines as needed. Place navigation and actions in their own row only when controls exist.
- For sans text, use system hyphenation only when a word is wider than a complete line. Keep the chosen font size; technical monospace values keep their existing line rules.
- Text styles use the selected app language from resource configuration. This keeps script shaping and hyphenation consistent with visible localized strings.
- Theme options, DNS mode summaries, and status filters use localized presentation labels while retaining stable stored keys and protocol names. A language change refreshes projected permission guidance without a process restart.

## Motion

Motion should feel crisp and utilitarian:

- Quick interactions use `120ms` timing.
- General state changes use `220ms`.
- Emphasized entry and exit transitions use `320ms`.
- Route transitions use `260ms`.
- A signature hand-off between two parts of the product uses `560ms`. Onboarding into the main screen is the only one.

Interaction scale is modest:

- Pressed surfaces can shrink to `0.98`.
- Selection can grow to `1.02`.
- Emphasis can reach `1.04`.

Compose implementation uses both cubic easing and spring motion. `MaterialTheme` receives `RipDpiMotionScheme`, derived from `RipDpiMotion`: Material fast, default, and slow specs map to the quick, state, and emphasized buckets, so Material and RDS components share one motion language. Reduced-motion behavior is mandatory:

- if animations are disabled, durations collapse to zero
- if reduced motion applies, durations are reduced and infinite motion is disabled
- press and emphasis springs must remain controlled and not become playful bounce animations
- shared controls and screens should consume semantic motion presets from `RipDpiMotion` instead of rebuilding raw tweens and visibility transitions inline
- quick, state, emphasized, and route buckets should remain distinct and should map to borders or alpha, content settling, section reveal, and navigation respectively
- infinite motion should be limited to status or progress signals that already respect reduced or static motion; the Status link tile and the first-launch signal line are two, and each shows a still frame for each state when motion is reduced
- a value that animates every frame is read in the draw or layer phase, not in composition

## Iconography

Icon rules are strict:

- screens and components import icons only through `RipDpiIcons`
- standalone action and navigation icons use `24dp`; inline markers may use `16dp` or `18dp`
- SettingsRow navigation chevrons use `24dp`; leading settings, feedback, DNS, import, and recovery symbols use `32dp` inside a `40dp` circle for visual balance with the readable text scale
- compact action density changes padding; action and dismiss glyphs still use `24dp`
- chip glyphs use `18dp`; selection uses the existing state styling and keeps label size stable
- visible icon size is separate from the minimum `48dp` interactive area
- Launcher artwork previews use their matching asset backgrounds in both app themes and keep the full silhouette inside the mask. Foreground magnification follows each asset inset; do not apply one zoom to every artwork. Keep foreground assets and launcher aliases unchanged.
- the action and navigation icon language is outlined Material
- exceptions are limited to app assets and illustration surfaces
- iconography should read as utility chrome, not branding

## Theme Variants

RIPDPI has four runtime presentation dimensions:

- Light theme: the baseline defined in the YAML tokens above
- Dark theme: same hierarchy and semantics, inverted for low-light use without changing personality
- Contrast level: `Standard`, `Medium`, and `High`
- Dynamic color: off by default; an opt-in Settings switch on Android 12 and later

The contrast level follows the system setting on Android 14 and later (`UiModeManager.getContrast()`, updated while the app runs) and is `Standard` on older versions. Each level selects its generated Material 3 scheme, so Material-hosted and RDS components change together. Contrast changes tighten readability rather than recolor the app.

Agents should preserve semantic role names across variants rather than introducing theme-specific content branches unless a screen is intentionally showing theme comparison.

## Persona (Guided/Advanced)

RIPDPI uses one global persona, `Guided` or `Advanced`, set during onboarding and changeable from Settings.

- Guided keeps state visible but collapses low-level controls behind in-place Advanced expanders; it may choose defaults such as an automatic traffic-path strategy and one-tap apply only when verdict confidence is HIGH
- Guided must present a choice at MEDIUM or LOW verdict confidence instead of silently applying a recommendation
- Advanced exposes the full operator surface: probe matrix, replay, PCAP, archive export, profile binding, chain editing, TTL, engine parameters, CLI overrides, protocol grids, and manual strategy controls
- every Advanced-only control remains reachable from Guided through an in-place `Advanced` expander on the same screen or flow, not by requiring a separate hidden route
- persona changes must not fork the visual language; they adjust disclosure depth, autonomy, and defaults while preserving the same scaffolds, tokens, and status semantics

## Foreground Notification

The status notification answers one question: is the connection up, and in which mode? `core/service/.../service/lifecycle/alert/ConnectionNotification.kt` owns its states and text, and `ForegroundNotificationController` owns publication for VPN and proxy.

| State | Title | Text | Action |
|---|---|---|---|
| Connecting, Reconnecting, Stopping | `Connecting…`, `Reconnecting…`, `Stopping…` | None | Stop, except while stopping |
| Connected | `Connected · VPN` or `Connected · Proxy` | Received and sent bytes; the system timer shows the duration | Stop, unless the Android kill switch blocks it |
| Connected with a warning | `Connected · VPN · warning` | Same | Same |
| Paused | `Paused` | Deadline or pause phase | Resume now, Stop |
| Failed, service still alive | `Connection lost` | `Open RIPDPI to reconnect.` | Stop |

- The warning title reports an active impairment only: a lost foreign exit or an engine error. Home also keeps the warnings accumulated during the session and names the cause.
- `Reconnecting…` shows only while a network handover is in progress. A finished handover returns to `Connected`.
- Session counts, RTT and other telemetry stay in Diagnostics.
- A failed connection posts a separate `Connection lost` alert on its own channel, because the status notification usually leaves with its service. It stays silent when the app is visible, after unfinished stop cleanup, and after VPN consent loss.
- The status channel uses `IMPORTANCE_LOW`. Only the alert channel may make sound.

## Screen Recipes

Each screen has one scaffold, one layout recipe, and one contract. Look up the screen here, then read its recipe and contract below.

| Screen | Scaffold | Layout recipe | Contract |
| --- | --- | --- | --- |
| Status (Home) | `RipDpiDashboardScaffold` | Two-column dashboard split | [Status](#status) |
| Diagnostics | `RipDpiScreenScaffold` | Diagnostics evidence panel | [Diagnostics](#diagnostics) |
| Logs and History | `RipDpiScreenScaffold` | Monospace log stream | [Logs](#logs) |
| Settings | `RipDpiSettingsScaffold` | Dense settings list | [Settings](#settings) |
| Connection and editors | `RipDpiScreenScaffold` | Dense settings list | [Connection](#connection) |
| Onboarding, auth, and permissions | `RipDpiIntroScaffold` | Intro hero and footer flow | [Onboarding](#onboarding) |

## Layout Recipes

### Two-column dashboard split

- On expanded and wider windows, split the primary and supporting columns when both fit. Otherwise, stack the primary content above the supporting content.
- The primary column holds current state, primary actions, and live remediation. The supporting column holds overview, history, and lower-priority context; it stays collapsible unless active state needs attention.
- Separate concerns with section gaps and card boundaries, not nested background panels. Do not stretch cards edge to edge or add a third action rail.

### Dense settings list

- Use `RipDpiSettingsScaffold` for list-heavy settings and `RipDpiContentScreenScaffold` for bounded detail flows, both at form width.
- Each category is a `SettingsCategoryHeader` plus one primary `RipDpiCard` that holds `SettingsRow`, fields, or toggles.
- Density comes from compact rows and a stable divider rhythm, not from smaller hit targets.
- A banner sits immediately above the affected category card, only when state needs it. Routine setup health belongs in rows.
- Do not mix free-floating controls, bespoke cards, and row groups in one category.

### Diagnostics evidence panel

- Frame evidence in `RipDpiCard` and group it with `SettingsCategoryHeader`, `SettingsRow`, `StatusIndicator`, and monospace value roles.
- Give workflow controls, progress, verdict, recommendation, and latest evidence separate card or section boundaries.
- Put labels at the start and stable values at the end or below. Use semantic tone only where it changes the operator's decision.
- Open session, event, and probe detail in `RipDpiBottomSheet` or a dialog instead of expanding the main stack.
- Do not use ungrouped long text or feature-local tinted containers.

### Monospace log stream

- Put one dominant `LogsStreamCard` under a compact control row. Open filters and secondary actions in sheets.
- Render every entry with `LogRow`. Use `SettingsRow` only for controls, binary filters, and facts.
- Keep timestamps, subsystem labels, and payload text in a compact monospace rhythm with quiet separators.
- Show empty and filtered-empty states as a card in the stream slot, so the layout does not jump.
- Do not wrap entries in cards, put banners between entries, or color routine rows.

### Intro hero and footer flow

- Use `RipDpiIntroScaffold` with `rememberRipDpiIntroScaffoldMetrics()` for the top action, centered hero and footer.
- The hero holds an illustration or badge, a title, a body, and optional inline content.
- The top row holds only skip, dismiss, or light navigation. Primary decisions belong in the footer action cluster.
- Keep the footer at the bottom when the content fits. When large text or the keyboard reduces the available space, scroll the entire form and keep all controls at full size.

### Persona disclosure

- Every Guided screen that owns expert controls uses an in-place Advanced expander.
- A collapsed summary states which state exists, so a Guided user sees it before expanding.
- Advanced-only destinations stay reachable through the owning Guided surface or Settings.
- Do not create parallel Guided and Advanced screen trees for the same task.

## Screen Contracts

### Status

- The hero is the actuator on the elevated card. Its link tile takes the `signal` color for packets while connecting or connected, `warning` for a warning, and `destructive` for a failure. A press on the connection button makes a loose plug lean toward the socket, and the button shrinks to `0.98`. The first time the tile shows a loose plug, the plug leans once by itself, as the hint that it can be moved. The plug moves on a spring: it overshoots a little when it seats and does not when it comes out. Each contact that makes moves the socket back a little and clicks the latch, and a ring spreads from the socket when the plug is home. When the session goes live the sent lane starts first and the received lane one quick bucket later. On a failure the packets slow to a stop and the plug shakes once in the emphasized bucket. When the session ends, the packets in the cable run out to its ends and the plug comes out. A drag that starts on the plug moves it: into the socket connects with no session, and out of it asks to disconnect a live session. A touch elsewhere on the tile stays a scroll, and the drag is off while connecting, after a failure, while paused, and with reduced motion. The connection button stays the accessible path. The hero takes the sent and received traffic levels from the packet counters of the session, once a second, on a logarithmic scale. A live link at rest with an empty cable takes no frame until its next packet is due. With animations off or reduced motion nothing moves: each state shows a still frame, with packets at the spacing of the traffic in four steps. A right-to-left layout mirrors the figure.
- The state headline text cross-fades on a state change in the quick bucket, as its symbol does; one node owns the text and the polite live region, and with animations off it is plain text.
- The session clock uses `heroValue`, sits inside the link tile at its start edge, and shows only while a session is live. It takes two fifths of the tile and shrinks to fit, and the figure moves aside for it in the emphasized bucket. The tile keeps its height, so the connection button does not move when a session starts. Its colons take the `signal` color once per second and fade back; reduced motion keeps plain colons.
- A measured value is a readout: its label above the value in `readoutValue`. Only a readout that opens a detail has a fill and an outline. Readouts sit on two equal columns; when a value does not fit a column at a large font scale, every readout takes the full width.
- The primary pane holds, in order: `RipDpiConnectionActuator`, the advisory slot, and connection measurements.
- Pause and the applied configuration state (pending reconnect, reconnecting) sit in the hero card under the connection action, in that order, so every session action shares one surface. Pause is a ghost action; Reconnect and Cancel are secondary actions under a divider.
- The connection-health entry is the footer link of the connection measurements card. When nothing is measured and the path is not connected, the card holds only that link.
- The supporting pane (below the primary pane on compact widths) holds the `Modes & diagnostics` disclosure, collapsed by default. Its stable automation ID belongs to the clickable header; the collapsed and expanded IDs are state markers only. When the user opens it, its entries enter one after another with the staggered section entrance; with animations off, and when the screen restores it open, they are there at once.
- The disclosure holds three `StatusModeCard` entries in this order: Proxy only, Whole device, and Diagnose. Proxy only and Whole device name the scope; each shows its path (Direct, or Relay and the server), and has a configure affordance but no primary action. A card shows a status only while it is active or busy. The active card has the selected surface, and its status marker uses `signal` where `signal` holds 3:1 on that surface, and the card's content color where it does not (the light Medium and High contrast levels); the marker shape and the Active label carry the state without color. An inactive card shows no status, and its accessible state says Inactive. Only Diagnose has a primary action: it runs the Home analysis in place, and its body and configure affordance open Diagnostics. `RipDpiConnectionActuator` is the only connect and disconnect control in the app.
- After the cards come the optional diagnostic PCAP toggle and the Status diagnostic bottom-sheet host. Diagnostic detail lives in those sheets or in Diagnostics.
- A connection warning names the issue in the headline and stays with the actuator: one line says what it means, with Diagnose and View log. It has no copy affordance and no retry.
- A warning from session-long telemetry lasts one minute after its last new failure: DNS and TLS failures use their own stages, and other failed connections use Route. A live condition warns for as long as it lasts.
- The bypass strategy panel is one row by default: the passage name, or the step chain on one line. A tap opens the strategy scheme, the whole chain, the readout, and the labeled settings. It shows only the step chain of the strategy in use, never a diagnostics profile name. A strategy with no scene and no settings to open is a plain value without a fill.
- Primary actions fill the column on compact widths, so their edges match the cards.
- Connection measurements in a neutral state use the tonal card surface with no stripe or icon. Only a warning or critical measurement has them. Window, source, and snapshot details live in the latency detail and Connection health, not under the card.
- A connection fault message stays with the actuator. Do not repeat it in a banner. The fault state also offers two next steps under the message: Diagnose (opens Diagnostics, same destination as the Diagnose card's configure affordance) and View log (opens Logs), beside the Try again action and the copy affordance.
- Setup health, permission recovery, and lockdown guidance are items in the shared advisory slot, never permanent standalone banners. Show lockdown guidance whenever the configured path is the VPN, including idle, connecting, and a tunnel that just failed; do not show it for a proxy-only path. When the top item of the advisory card is a warning or an error, the card has the same leading tone stripe as a warning or critical measurement; the icon and the text carry the severity too, and a hint has no stripe. The remaining notices open under the `N more notices` toggle and enter in order with the staggered section entrance; with animations off they appear at once.
- Reserve accent and status color for the live connection, setup health, diagnostics verdicts, and recommendation state.
- The strategy panel scheme shows what the configured chain does to a packet. It is a flat diagram with no depth: the packet on the device at the left, the filter as a dashed line in the middle, the packet at the server at the right, and one line for each packet that the chain sends, in send order. The packet carries a fixed sample name on a reserved domain, never the real host. `signal` marks the host bytes of a live or connecting session, and the same cells are neutral when there is no session. Without a session the parts wait on their lines before the filter and no line has a result. Cells that left the device packet stay as dashed outlines with faint letters, so a cut keeps its place. A part fades out of the packet and fades in on its line; it does not travel across the labels. `warning` marks a decoy, and `destructive` marks a fake reset. These uses are the one exception to the status meaning of `warning` and `destructive`. A line that does not arrive ends as dashed outlines with a cross. A diamond marks where a line crosses the filter: filled while the filter still reads the flow, and an outline after a decoy made it stop. The container of an open scheme is `warningContainer` when degraded and `muted` in all other states. Do not use `success`, a check mark, or a blocked state in the scheme: it describes settings and does not prove what a filter does. Below the scheme, the readout says the same in words: what the filter reads, what the server gets, a line when the device cannot send raw packets and the engine sends a step in a plainer form, and that the scheme comes from settings and not from captured traffic. The scheme keeps its size at every font scale, as a diagram does; the readout follows the font scale. The scheme is not mirrored in a right-to-left layout, because it shows bytes in wire order. Hide the scene when another engine or custom rules replace the chain, or when saved edits wait for a reconnect. The scene is closed by default. It plays one flight when a tap opens it, and, while open, when the session locks or the strategy changes; it does not play on opening a locked screen; it loops only up to the DPI line while connecting and stays at its rest frame under reduced motion. Without root mode, the scene shows the plain cuts that the engine writes in place of hostfake, seqovl, and fakerst. It hides a chain that the engine refuses to start, a group that does not act on the first packet, and a chain whose cuts run backward, because the engine then sends the payload unsplit. The scene omits steps limited to later rounds.
- Do not reintroduce `HomeStatusCard`, `HomeDiagnosticsCard`, `HomeStatsGrid`, `HomeApproachCard`, or `HomeHistoryCard`; their old test tags are reserved for negative regression assertions. Do not add a large circular power button, decorative hero art, floating metric tiles, inline raw diagnostics tables, or the old two-column status and diagnostics split.

### Diagnostics

- Anchor the screen with `RipDpiTopAppBar` and `DiagnosticsSectionSwitcher`, followed by section content in the pager. On expanded and wider windows, open details in a pane when both panes fit. Otherwise, use a sheet.
- The Guided entry is a diagnostics-first funnel: one check button, a plain-language verdict for the network, and one-tap apply of the recommended traffic path.
- Apply a recommendation automatically only at HIGH confidence. At MEDIUM or LOW confidence, present the choices and state the uncertainty.
- Show remembered evidence for the network, such as "worked last time on this network", without claiming more certainty than the stored verdict.
- Dashboard, Scan, and Tools are the only sections (`DiagnosticsSection`). Attach new content to one of them before adding a section. Past sessions and events live in History (Connections, Diagnostics, and Events), which the Diagnostics top app bar opens. Advanced disclosure keeps the probe matrix, replay, PCAP, and archive export reachable.
- Dashboard owns the health summary, active profile, remembered-network state, and grouped warnings. Scan owns profile selection, workflow controls, live progress, the latest session, strategy reports, and the latest evidence; its actions stay in the scan card, never in a floating action button. Tools owns approach selection, preview and export actions, and optional debug or performance cards.
- Show one primary outcome with metadata from the same evidence source. Put historical and technical evidence below it, and name missing metadata explicitly.
- Group evidence with `RipDpiCard`, `WarningBanner`, `SettingsRow`, `StatusIndicator`, `RipDpiChip`, and `RipDpiBottomSheet`. Use monospace roles for IDs, domains, resolver names, protocols, and candidate labels.
- Destructive or high-risk actions sit behind explicit buttons or `RipDpiDialog`, never behind a row tap. Feedback goes through `RipDpiSnackbarHost` or semantic banners.

### Logs

- Logs is reachable from Diagnostics Advanced tools and from Settings, not only through previews or internal routes.
- Keep this order: `LogsToolbar` (status and the Filters entry), a search `RipDpiTextField` (not a Material `SearchBar`), then `LogsStreamSection`, which fills the remaining height as the screen's only vertical list.
- `LogsFiltersSection` opens in a scrollable bottom sheet with a Done action. Filters use `SettingsRow`, `RipDpiChip`, and `SettingsCategoryHeader`.
- Save is a top app bar action. Support-bundle sharing and Clear are items of `RipDpiOverflowMenu`. Clear asks for confirmation in a `RipDpiDialog` before it removes the logs.
- On expanded and wider windows, Logs shows the list beside the selected entry when both panes fit.
- Empty states use `RipDpiEmptyState` through `LogsEmptyState`, never a raw placeholder string.
- Copy, save, clear, and support-bundle feedback goes to a snackbar. The stream needs no simulated refresh delay.

### Settings

- Use `RipDpiContentScreenScaffold` only for narrower detail flows that do not behave like the main list.
- Settings does not repeat Connection: DNS, subscription status and failover, and profiles open from Connection, never from a Settings row.
- Keep four top-level groups: Connection (permission repairs, start on boot), Interface (language, theme, persona, icon), Privacy (data transparency), and Support (backup, maintenance, and the Logs row).
- Show actual values, such as the native language name, theme, persona, and icon. A navigation-only row keeps its chevron, without a repeated Manage value or an invented count.
- Use `WarningBanner` for tunneled-outbound cautions, permission guidance, and stateful advisories. Never encode state only through row description color.
- Edit through `RipDpiDropdown`, `RipDpiTextField`, `RipDpiConfigTextField`, and dialogs, not inline in row descriptions.
- The global Guided/Advanced persona control persists across process death. Advanced settings keep the same primitives and list language.

### Connection

- Connection replaces the former Config and Mode editor screens. Starter profiles are built-in starting points; saved user bundles are Profiles.
- Keep this order: the connection summary row that opens the profile sheet, runtime feedback (errors and the command-line override warning, shown only when present), the scope control, the path control, then the selected section.
- The scope control reads Whole device and Proxy only; the path control reads Direct and Relay. Both use the quiet `RipDpiSegmentedButton`, because they are settings that rarely change. Connection has no connect or disconnect control: connecting belongs to the Status actuator.
- The path control always shows the active path; an active Xray or AmneziaWG egress shows as Relay. Direct turns any of them off and keeps a relay profile selected. Relay reactivates the selected profile; without one it opens the Relay section, whose relay-off row opens the profile sheet.
- Scope and path changes apply to a running service through the reconnect coordinator.
- The profile sheet holds the starter profiles, relay profiles, Add profile, and paste and QR import. Applying the recommended profile keeps the scope and asks first, because it replaces other settings.
- The Direct section lists the DNS and bypass strategy rows and Run strategy test. Guided users see the strategy as Auto while the chain is untouched; a manual chain and Advanced users see the chain.
- The Relay section lists the relay, protocol, credentials, DNS, Subscription status, saved profiles, and Subscription failover rows; they are the only entries for the DNS, subscription, and saved-profile picker screens besides Diagnostics and Status advisories.
- The protocol grid, Profile ID binding, chain relay, TTL, engine parameters, Finalmask, manual path strategy, CLI overrides, and exact text fields live in `ModeEditorScreen`.
- Keep profile browsing and raw editing on separate surfaces. `PresetCard` is for starter-profile selection only; its selection state is semantic, never implied by position or accent color. Summary values use `SettingsRow`, with monospace values for addresses, ports, TTLs, and chains.
- `ModeEditorScreen` is a bounded form with network, relay, engine, and override sections, Save in the top app bar, and a persistent Cancel bottom bar. On expanded and wider windows, its intro, recovery and validation notices move to a supporting pane when both panes fit.
- Relay profile editors put their primary action in the top app bar through `RipDpiTopBarAction` (Save, or Connect in the AmneziaWG editor), and the body states the reason for a disabled Save.
- A secret field stays masked until the user taps the trailing Reveal `RipDpiIconButton`.
- Use `RipDpiConfigTextField` for multi-line or raw config, `RipDpiTextField` for discrete values, and `RipDpiSwitch` for boolean options.
- Validate at the field first and in a banner second. Validation, import, and destructive confirmation surface through `WarningBanner`, a snackbar, or `RipDpiDialog`, never only through placeholder text or a disabled button.

### Onboarding

- Use the intro hero and footer flow for onboarding, biometric, and permission screens.
- Offer persona selection before permissions, ask for each permission only when it is needed, and offer an optional first diagnostics check.
- The steps, in order: welcome (with the language choice), privacy, persona, scope, DNS, background guidance, own server, connection test, completion. `OnboardingPages` is the one list of steps. Guided skips DNS, background guidance, and own server; `OnboardingUiState.steps` gives the steps of the flow.
- The mode step offers only Whole device and Proxy only, as radio cards. Keep Xray import in the mode editor, not in onboarding.
- The DNS step lists the built-in resolvers as radio cards. The default resolver keeps the default DNS settings.
- The background guidance step states battery optimization, Always-on VPN, and Block without VPN in the words of the main-screen advisories. Its actions open system settings; the step requests no permission.
- The idle connection test explains each system dialog before Start test can open it: a notification note when Android will ask, the VPN permission note for Whole device, and the local proxy note for Proxy only.
- Every exit shows the completion step first: Skip setup, Skip test, Finish without testing, and a passed test. It states the interface, the traffic mode, the DNS resolver, the number of saved servers when there is one, and the test result. Its Done completes onboarding; after a passed test, Disconnect is the second exit.
- While the test runs, Cancel replaces Start test, and Back also cancels it. The step stays in place and the test is idle again.
- The current step survives process death. The test starts idle again.
- Use larger spacing and a stronger title treatment while keeping the calm low-chroma personality.
- The scene stage stays pinned above the pages: one drawn scene for each step, with the ghost and the tombstone of the app icon. Each scene shows the choice of its step, and the connection test and its result play on the last two, which share one scene. Without a passed test the last scene clears its barriers, so it shows no failure. The scene follows the pager position. The stage is decoration with no semantics, and with motion off each scene is one still frame.
- In a window shorter than `600dp`, and at a font scale of 150% and above, one step badge takes the place of the stage; in a landscape window shorter than `480dp` the badge sits in the top row. Page titles share one height. The badge icon, the page fade and blur, and the indicator widths follow the pager position; the blur needs API 31 and is the only blur in the app.
- Where the badge shows, `RipDpiSignalField` runs behind it: flat before the connection test, one travelling packet while it runs, a stream of packets in `signal` when it passes, and a break in `destructive` at the failed stage. The line is not drawn when the badge sits in the top row.
- `RipDpiHandOffReveal` above the navigation host opens the main screen as a circle from the scene stage or the step badge when onboarding completes. With animations off it is a cut. [docs/design/onboarding.md](docs/design/onboarding.md) gives the reasons.
