# Security policy

Droiduin is in early development. The app sandbox hasn't had an outside security review, so don't rely on it to contain apps you don't trust.

## Supported versions

Only the latest release gets security fixes.

## Reporting a vulnerability

Please report security problems privately, not in a public issue:

1. Open the repository's **[Security](https://github.com/allenguarnes/droiduin/security)** tab.
2. Choose **Report a vulnerability** and describe the problem.

Useful in a report: the Droiduin version (`droiduin --version`), your Linux distribution and desktop, what an app or a file can do that it shouldn't, and steps or a small test app that show it.

You should get a first answer within a week. Please give us a reasonable time to fix the problem before you publish it. Reporters are credited in the release notes unless they ask not to be.

## What counts

- An app reading or changing files, data or settings outside its sandbox, or another app's data.
- An app getting a permission, your location, contacts, accounts or other data you didn't allow.
- An app passing a network rule, block rule or VPN it should be held by.
- An APK or bundle that harms the system when installed or inspected, before it ever runs.
- Passwords or sign-in tokens written to logs unblanked.

Problems in an Android app itself, in microG or in the Chromium engine belong with those projects, unless Droiduin's way of running them causes the problem.
