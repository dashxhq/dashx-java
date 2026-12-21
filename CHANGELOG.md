# Changelog

All notable changes to `dashx-java` and `dashx-spring-boot-starter` are documented in this file. Both are published with the same version. Format loosely follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), versions follow [SemVer](https://semver.org/).

## [Unreleased]

## [1.9.0] - 2026-12-21

### Added

- **`StartLiveNotificationInput.integrationId`** names the APNs or FCM integration a Live Notification is sent through. DashX needs it when the environment has several integrations of that kind, as when two apps share an environment: without it, DashX refuses the start instead of sending through another app's credentials.
- **Dismissals that hold a key.** `StartLiveNotificationInput` takes `dismissalScope` (`RUN`, the default, or `KEY`) and `dismissalHoldSeconds`. Once the user dismisses a `KEY` run on a device, no run of its key shows there until you end the key or the hold passes (30 days by default).
- **`StartLiveNotificationInput.presence`**: `WHILE_AWAY` keeps an Android card back while the app is in the foreground; `ALWAYS`, the default, shows it at once.
- `LiveNotification` returns `dismissalScope`, `dismissalHoldSeconds` and `presence`.

### Changed

- `startLiveNotification` refuses, before the round trip, a `dismissalHoldSeconds` without the `KEY` scope or outside 1 to 2592000 seconds, as DashX does.

## [1.8.0] - 2026-12-12

### Added

- **Live Notifications.** `startLiveNotification`, `updateLiveNotification` and `endLiveNotification` drive Live Activities on iOS and Live Updates on Android, and `getLiveNotification`, `listLiveNotifications` and `aggregateLiveNotifications` read them back. Inputs are checked before the request with the rules DashX applies: key lengths, `ACCOUNT`, `GROUP` or `ACCOUNT_SEGMENT` recipients (at most 1,000), a start alert with a title and a body, a valid dismiss policy, and a lower bound on the 4 KB payload limit.

Releases before 1.8.0 are not recorded here.

[Unreleased]: https://github.com/dashxhq/dashx-java/compare/1.9.0...HEAD
[1.9.0]: https://github.com/dashxhq/dashx-java/compare/1.8.0...1.9.0
[1.8.0]: https://github.com/dashxhq/dashx-java/releases/tag/1.8.0
