# SmartStock design system

The final shared stylesheet is `src/main/resources/static/css/design-system.css`. All 32 page templates load it after their existing module styles. Use the `--ds-*` tokens for new UI.

- Palette: background #f4f7fa, white surfaces, borders #e3e9f0, fields #cfd8e3, rows #edf1f5, blue #1746a2, active #e6efff, teal #0b7285, tint #eef6f8, text #0f1b33, secondary #5b6577, nav #44506a, empty #fafcfe.
- Inter with system fallback; page titles 36/28px, section titles 20px, KPI 30px (smaller on narrow screens), body 15px, labels 14px, helpers 13px.
- Sidebar 248px, desktop header 72px, mobile 64px; desktop content 32px/40px; cards 16px, controls 10px, minimum control target 44px.
- Existing drawer breakpoint 1100px; mobile form grids single column, dashboard and daily closing KPIs two columns. Keep table scrolling local.
- Preserve semantic status colors, form bindings, permissions, QR behavior and receipt print styles.
- Existing module-specific rules remain; do not add competing global overrides. Verify populated and empty states, keyboard navigation and 390px layouts in a running application before release.
