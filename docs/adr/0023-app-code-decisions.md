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
