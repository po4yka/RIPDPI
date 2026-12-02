# ADR 0023: app code decisions

> Status: Accepted. Decision date: 2026-12-02.

## Context

The structure work for epic `EPC-1796024149053262` moved the files of the `app` module into a layered package tree. Some declarations moved alone into a new or existing file, so a comment above them has no rename source for the comment ratchet and cannot stay in the code. These decisions moved out of those comments. The code keeps the behavior. This file keeps the reason.

Paths in the headings are relative to `app/src/main/kotlin/com/poyka/ripdpi/`.

## Decisions

### subscription/selector/SelectorUrltestModule.kt#SelectorReloadScope

`SelectorReloadScope` qualifies the application-lifetime coroutine scope that the selector coordinators watch on: the reload coordinator of `proxyimport` and the urltest coordinator of `subscription`. The qualifier and its provider are in `subscription`, because `proxyimport` is the higher layer and uses `subscription`.

### subscription/refresh/SubscriptionHost.kt#subscriptionHost

`subscriptionHost` returns the host of a subscription URL without scheme, userinfo, port, path, query, or fragment. An IPv6 literal keeps its brackets. The function returns `""` when there is no host. Unlike `java.net.URI`, it accepts hosts with `_`, which real subscription servers use.

### platform/launcher/MainActivityComponent.kt#mainActivityIntent

`proxyimport.ImportHandlerActivity` and `subscription.SubscriptionStatusNotifier` open the main activity by its component name, not by its class. Both packages are below `activities`, and `activities` uses them, so a class reference would close a package cycle. The manifest names the same class, and `MainActivityShellControllerTest` checks that the name is the class of `MainActivity`.

Trade-off: the compiler does not check the name. If `MainActivity` is renamed or moved, the build still passes and only that unit test fails. Run the test after any change to `MainActivity`.

### ui/theme/state/RipDpiComponentTones.kt

The tone and variant enums of the shared components (`RipDpiCardVariant`, `RipDpiDialogTone`, `WarningBannerTone`, `RipDpiMeasurementTone`, `LogRowTone`, `RipDpiStaleTier`) are in the theme, because the theme maps each value to a role and a color. The components use them; the theme does not use the components.

`RipDpiMeasurementTone.Nominal` is neutral, not green. It reports that the indicators are in range, which is the resting state. A success color would give the resting state more weight than a real problem. `Nominal` also has no stripe or icon, so only a real problem draws the eye.

`RipDpiStaleTier` sorts the age of displayed data:

- `Fresh`: less than 5 s. The data is updating now; the spec shows a pulse.
- `Recent`: 5 s to 1 min. The data is still accurate.
- `Aging`: 1 min to 5 min. The data is probably accurate; refresh it before a time-sensitive decision.
- `Stale`: 5 min to 30 min. Refresh the data before you act on it.
- `Expired`: more than 30 min. Treat the data as historic.

### ui/components/foundation/RipDpiContentViewport.kt#LocalRipDpiContentViewportHeight

`LocalRipDpiContentViewportHeight` is the free height of a scrolling content scaffold. Content that is alone on the screen reads it to center itself. The scaffolds provide the value, and the screen chrome reads it, so the local is in `foundation`, below both.

### ui/navigation/NavigationGraphs.kt#ConnectionGraph

`ConnectionGraph` and `SettingsGraph` are the type-safe keys of the nested Connection and Settings graphs, so `NavHostController.getBackStackEntry` can match a graph. They are not in `Route`, because a graph is a wrapper and never a leaf of the back stack. They stay in `ui.navigation` with `Route`: the navigation library stores their serial names, which are their fully qualified names, in the saved back stack. The navigation host that builds the graphs is in `ui.shell`.

### ui/feature/home/actuator/RipDpiConnectionActuatorText.kt

- `ActuatorHeadline`: the state is the main status text of the header. It uses the foreground ink. Only the degraded and fault states use a semantic color, and each state has its own symbol, so color never carries the state alone. The metadata stays neutral.
- `ActuatorStateText`: the state text cross-fades when it changes, as the symbol beside it does. One node owns the text and the live region. The two copies that fade have no semantics, so a change is announced once. With animations off, it is plain text.
- `ActuatorRouteLabels`: the trailing label shows one line, because a saved profile name can be long and the header height must stay stable.
