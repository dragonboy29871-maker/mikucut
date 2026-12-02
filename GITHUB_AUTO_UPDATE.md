# MikuCut GitHub update checks

MikuCut checks the public GitHub Releases Atom feed for the repository
`dragonboy29871-maker/mikucut` every 30 seconds while the application is open.

- Android starts checking when the activity enters the foreground and stops polling when it leaves. A newer release produces a prompt linking to its GitHub release page; Android controls APK installation and requires user approval.
- Windows, macOS and Linux desktop builds check every 30 seconds while the desktop application is running. A newer release produces a prompt linking to the GitHub release page. The current desktop starter does not silently replace its running installation.
- iOS does not have an installable app in this source yet. Once an iOS app is distributed, App Store updates remain controlled by iOS/App Store; an app cannot silently replace itself.

The public Atom feed is used instead of polling GitHub's unauthenticated Releases REST API, which has a much lower rate limit. Polling is foreground-only on mobile and app-open-only on desktop; no operating system promises a 30-second background execution interval.

## Publishing

Publish a versioned GitHub Release (for example, tag `v0.4.2`) and attach the platform artifacts. Open clients will discover the new release on their next poll, no later than roughly 30 seconds after the feed becomes visible while they are running and online.

## Important limitations

This is automatic update **detection**, not universal silent installation. Android requires installation approval; macOS signing/notarization and OS protections apply; Linux installation depends on package format and permissions; iOS updates are managed by the App Store. The desktop application is still a starter shell, not a feature-complete video editor.
