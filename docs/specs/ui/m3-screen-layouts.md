# ui/m3-screen-layouts Specification

## Purpose
Rearrange the main screen families to Material 3 canonical layouts and action placement so each window size class gets a layout made for it.

## Requirements

### Requirement: REQ-UIX-M3L-LISTDETAIL — List-detail screens

Diagnostics, History, Logs, and Settings MUST show list and detail panes together when both fit on expanded and wider windows and MUST show one pane at a time on compact windows. Back MUST return from detail to list on compact windows.

#### Scenario: List-detail screens

- **WHEN** a user opens an item on an expanded window
- **THEN** the detail appears beside the list and the list keeps its scroll position

### Requirement: REQ-UIX-M3L-SUPPORTING — Supporting-pane screens

Config editors and Home MUST use a supporting pane when both panes fit on expanded and wider windows. The Home connection actuator MUST stay the primary control.

#### Scenario: Supporting-pane screens

- **WHEN** a user opens a config editor on an expanded window
- **THEN** the editor and its supporting help or preview are visible together

#### Scenario: Read the session clock at 200% font scale

- **WHEN** a live session reaches 100 hours on a 320dp screen with 200% font scale
- **THEN** the clock shows all hours, minutes and seconds on one line in both layout directions
- **AND** the link tile keeps its height and the connection button stays in place

### Requirement: REQ-UIX-M3L-ACTIONS — Material action placement

Each screen's primary action MUST use a FAB, extended FAB, top app bar action, or floating toolbar. Destructive actions MUST keep confirmation. A screen whose main task is a choice between alternative actions in one workflow card (Diagnostics scan) MAY keep them as in-content buttons in that card.

#### Scenario: Material action placement

- **WHEN** a user looks for the main action on a screen
- **THEN** it is in a Material 3 action placement with a visible label or content description

### Requirement: REQ-UIX-M3L-SEARCH — Search in long lists

Logs and History MUST offer a search field that filters the visible list. Material 3 SearchBar replaces it once it is available without an experimental opt-in.

#### Scenario: Search in long lists

- **WHEN** a user types a query in Logs
- **THEN** only matching rows remain and clearing the query restores the list

### Requirement: REQ-UIX-M3L-REMAINING — Remaining screen families

All other screen families MUST use the shared app bars, component facade, and width rules, with no clipped content at 200% font or in RTL.

#### Scenario: Remaining screen families

- **WHEN** each remaining screen renders at 200% font in Arabic
- **THEN** no content clips and all actions stay reachable

### Requirement: REQ-UIX-M3L-GRID — Responsive spacing and widths

Screens MUST use the shared [layout scale](../../../DESIGN.md#layout). A form, its toolbar and its actions
MUST share the same width limit. The grid MUST account for the space left by navigation and the text scale.

#### Scenario: Change the available width

- **WHEN** a window grows from 390dp to 768dp and then 1440dp
- **THEN** the grid has four, eight and twelve columns respectively, and a form stays centered at up to 560dp

#### Scenario: Insufficient width for a supporting pane

- **WHEN** navigation or a larger font leaves too little room for two readable panes
- **THEN** Home and the mode editor show the same controls and notices in one column

#### Scenario: Select a server in a large imported bundle

- **WHEN** a user selects a server near the end of a long list and the operation fails
- **THEN** the server card shows the error beside its actions and the list retains its position
