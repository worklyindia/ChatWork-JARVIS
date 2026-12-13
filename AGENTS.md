# Repository-wide development rules

## ChatWork visual theme contract (mandatory)
- Every newly created or modified ChatWork page MUST support both light and dark mode from the shared theme. Do not invent page-specific canvas/background colors.
- Light page canvas/background is exactly `#F2F2EF`.
- Dark page canvas/background is exactly `#0E1013`.
- Use the existing shared theme tokens/components (Compose: `MaterialTheme.colorScheme.background`, `surface`, `onBackground`, `onSurface`; native Android: `ChatWorkTheme`). Do not hardcode separate light/dark page backgrounds in a screen.
- Cards, dialogs, sheets, input fields, dividers and selected controls may use the shared semantic surface/container/outline/accent tokens. The page canvas itself must remain the exact values above.
- Never use Android Monet/dynamic color or a component library default to override the required canvas colors.
- Status bar, navigation bar, edge-to-edge insets and the page root must visually continue the same active canvas color; avoid seams or blank strips.
- All text/icons must use semantic on-colors and remain legible in both modes. Do not use fixed white/black text on a theme-dependent surface.
- Preserve user-selected wallpaper/background behavior where that feature is intentionally active; do not let it silently change the normal page canvas.
- AI Chat page is protected: do not change its established visual design/background unless the task explicitly asks for it.
- Before marking a page complete, inspect both light and dark code paths, search for hardcoded background/text colors, and run the relevant build/tests. Record any device-only checks that remain.
- For new UI, prefer shared theme tokens over new color literals. If a genuinely new semantic color is needed, add it centrally to the theme palette and document its light/dark values.
