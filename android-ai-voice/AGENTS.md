# Android UI implementation rules

Follow the repository root `/AGENTS.md` theme contract for every Android screen.

## Required implementation pattern
- Jetpack Compose page root: `Modifier.background(MaterialTheme.colorScheme.background)` or a `Surface` using `MaterialTheme.colorScheme.background`.
- Native View page root: resolve the mode through `ChatWorkTheme`; do not introduce a local background palette.
- Use `MaterialTheme.colorScheme.surface` / `surfaceVariant` for cards and controls, and `onSurface` / `onSurfaceVariant` for foregrounds.
- Keep the app-wide canvas tokens centralized in `openuiphone/ui/theme/Color.kt` and enforced in `openuiphone/ui/theme/Theme.kt`.
- For status/navigation bars, use transparent system bars with the same themed root drawn behind them and correct light/dark system icon contrast.
- Do not create a new color scheme or use `Color(0x...)` for a page canvas. Accent/illustration colors are allowed when they are not replacing the canvas.
- When creating a new Activity, apply the shared window/inset helpers and verify its root background in both modes.
