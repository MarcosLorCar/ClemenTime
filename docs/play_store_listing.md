# Google Play Store Listing Guide

Reference copy, Play Console settings checklist, and screenshot storyboard for ClemenTime on Google Play (`com.marcoslorcar.clementime`).

> **Note:** Per-release "What's new" notes (`whatsnew-en-US` and `whatsnew-es-ES`) are generated and uploaded automatically by [`.github/workflows/release.yml`](../.github/workflows/release.yml) via [`scripts/generate_release_notes.py`](../scripts/generate_release_notes.py). Store listing metadata, screenshots, and App Content declarations below are managed in Google Play Console.

---

## Play Console Action Checklist

- [ ] **Store listing (`en-US` & `es-ES`):** Paste the updated short and full descriptions below (and optionally update the app name to include a keyword subtitle).
- [ ] **App content → Target audience and content:** Restrict target audience to **16+** (or **18+**) so the listing no longer opts into the *Play Families Policy* badge. This aligns Play Console with [`PRIVACY_POLICY.md`](../PRIVACY_POLICY.md) (which states the app is not intended for children under 16) and avoids unnecessary Families Policy review restrictions.
- [ ] **App content → Data safety:** Confirm that *Device or other IDs* (used for anonymous Firebase Installation IDs in FCM push notifications) is marked as **Optional**, since users can choose **Fully Offline** mode during onboarding or in Settings.
- [ ] **Store settings → Category:** Review whether to keep **Productivity** or switch to **Education** for stronger organic discovery on university timetable searches.
- [ ] **Store listing → Phone screenshots:** Replace the 7 mixed-language legacy captures with fresh, uniform, language-specific sets for `en-US` and `es-ES` (see storyboard below).
- [ ] **Store listing → Tablet / Foldable screenshots:** Add 2–3 large-screen captures showcasing the adaptive `NavigationSuiteScaffold` layout.

---

## English (`en-US`)

### App Name (max 30 chars)

- Clean: `ClemenTime` *(10 chars)*
- With keywords: `ClemenTime: Timetable & Exams` *(29 chars)*

### Short Description (max 80 chars)

```text
University timetable, exam calendar & lab optimizer — offline-first, ad-free.
```
*(77 / 80 chars)*

### Full Description (max 4,000 chars)

```text
ClemenTime is a modern, privacy-first timetable and exam planner built for university students. Organize your classes, automatically find conflict-free lab combinations, and keep track of your exams — completely free, open-source, and ad-free.

KEY FEATURES

• Smart Lab & Subgroup Optimizer
Have overlapping lab or practice groups? Pin the groups you need, ignore classes you don't attend, and let ClemenTime automatically find the best conflict-free schedule — prioritized for maximum free days or the most compact timetable, with instant weekly previews.

• Exam Calendar & Agenda
Keep all your exams alongside your timetable in both Calendar and List views. Sync official faculty exam calendars automatically or add your own midterms and finals, complete with room details, countdowns, same-day conflict alerts, and high-contrast calendar mode.

• Multi-Faculty Catalog & Manual Flexibility
Import official schedules directly from supported faculties — currently ESI (Ciudad Real) and ESII (Albacete) at UCLM — import custom JSON schedules, or build your timetable from scratch for any university or school. Supports annual schedules, semesters, trimesters, quarters, or up to 8 custom academic periods.

• Automatic Updates with Change Preview
Opt in to instant push notifications when your faculty updates official class times, rooms, or exam dates. Review every change in a clear before-and-after diff before applying — your manual edits, notes, and attached files stay protected.

• Home Screen Timeline Widget
Check today's or tomorrow's classes at a glance right from your home screen, with dynamic time centering and scrollable gaps.

• Subject Notes & File Attachments
Attach notes, syllabus links, and local files directly to each subject so everything stays in one place.

• Export & Backup
Export your full academic schedule to .ics (Google Calendar, Outlook, Apple Calendar) or save and restore full JSON backups anytime.

• Material You & Adaptive Design
Built with Material 3 dynamic color plus 5 curated palettes, Light/Dark modes, high-contrast cards, customizable timetable hours, a live "Now" indicator, professor details on class cards, and adaptive layouts for phones, foldables, and tablets.

PRIVACY FIRST
No account, no tracking, no ads. Choose Online Services for official schedule sync and push alerts, or switch to Fully Offline mode for zero background network activity.
```

---

## Spanish (`es-ES`)

### Nombre de la app (máx. 30 caracteres)

- Limpio: `ClemenTime` *(10 caracteres)*
- Con palabras clave: `ClemenTime: Horario y Exámenes` *(30 caracteres)*

### Descripción breve (máx. 80 caracteres)

```text
Horario universitario, exámenes y optimizador de prácticas. Sin anuncios.
```
*(73 / 80 caracteres)*

### Descripción completa (máx. 4,000 caracteres)

```text
ClemenTime es un planificador moderno de horarios y exámenes diseñado para estudiantes universitarios. Organiza tus clases, encuentra automáticamente combinaciones de prácticas sin solapamientos y lleva al día tus exámenes: gratis, de código abierto y sin anuncios.

FUNCIONES PRINCIPALES

• Optimizador de Prácticas y Laboratorios
¿Tus grupos de laboratorio se solapan? Fija los grupos que prefieras, ignora las clases a las que no asistas y deja que ClemenTime calcule automáticamente las mejores combinaciones sin conflictos — priorizando más días libres o un horario más compacto, con vista previa semanal al instante.

• Calendario y Agenda de Exámenes
Consulta todos tus exámenes junto a tu horario en vista de Calendario o Lista. Sincroniza automáticamente los calendarios oficiales de tu facultad o añade tus propios parciales y finales, con aula, cuenta atrás, avisos de exámenes coincidentes y modo de alto contraste.

• Catálogo Multifacultad y Creación Manual
Importa horarios oficiales directamente desde facultades compatibles — actualmente ESI (Ciudad Real) y ESII (Albacete) de la UCLM —, importa archivos JSON personalizados o crea tu horario desde cero para cualquier universidad o centro. Compatible con cursos anuales, cuatrimestres, trimestres o hasta 8 periodos personalizados.

• Actualizaciones Automáticas con Vista Previa de Cambios
Activa los avisos instantáneos para enterarte cuando tu facultad cambie aulas, horas o fechas de examen. Revisa cada cambio antes de aplicarlo en un resumen claro de "antes y después", manteniendo siempre a salvo tus ediciones manuales, notas y archivos adjuntos.

• Widget para la Pantalla de Inicio
Consulta las clases de hoy o de mañana de un vistazo desde tu escritorio, con centrado dinámico según la hora y huecos desplazables.

• Notas y Archivos Adjuntos por Asignatura
Guarda apuntes, enlaces y documentos locales directamente en cada asignatura para tenerlo todo organizado.

• Exportación y Copias de Seguridad
Exporta tu horario completo en formato .ics (Google Calendar, Outlook, Apple Calendar) o realiza copias de seguridad y restauraciones en JSON cuando quieras.

• Diseño Material You y Adaptativo
Material 3 con color dinámico y 5 paletas de color, modo claro/oscuro, tarjetas de alto contraste, rango horario personalizable, línea de hora actual, profesor en cada tarjeta y diseño adaptado a móviles, plegables y tablets.

PRIVACIDAD ANTE TODO
Sin cuentas, sin rastreo y sin anuncios. Elige Servicios en línea para recibir actualizaciones oficiales o activa el Modo sin conexión para cero actividad de red en segundo plano.
```

---

## Screenshot Storyboard

### Automated Generation (Compose Preview Screenshot Testing)

Phone (`1080×2340`) and 10" tablet (`1920×1200`) screenshots for both `en-US` and `es-ES` can be rendered headlessly from Compose Previews in [`app/src/screenshotTest/java/com/marcoslorcar/clementime/screenshots/StoreScreenshotPreviews.kt`](../app/src/screenshotTest/java/com/marcoslorcar/clementime/screenshots/StoreScreenshotPreviews.kt):

```bash
./gradlew :app:updateDebugScreenshotTestDefaultTestSuite
```

Generated PNGs are written under `app/src/screenshotTestDefaultDebug/reference/com/marcoslorcar/clementime/screenshots/StoreScreenshotPreviewsKt/` (git-ignored) and can be copied directly to your Play Store asset folder.

> **Note:** The Home Screen Widget shot (`PhoneEn06WidgetHomeScreen` / `PhoneEs06WidgetHomeScreen` in [`StoreWidgetPreview.kt`](../app/src/screenshotTest/java/com/marcoslorcar/clementime/screenshots/StoreWidgetPreview.kt)) uses the real `buildTimelineSegments` and `widgetTextLayout` engine on a clean abstract Material You home screen, so no personal phone screenshot is required.

### Guidelines
- Capture **separate, language-consistent sets** for `en-US` and `es-ES` (never mix English and Spanish UI in the same listing).
- Use a **uniform resolution and aspect ratio** across every phone screenshot (e.g., `1080×1920` or `1080×2400`) with clean status bars (e.g., Android Demo Mode) and no awkward word-wrapping on class cards.
- Add optional short top headlines in a consistent frame to highlight the feature in each screenshot.

### Recommended Phone Shots (6–8)

1. **Daily Timetable:** Main `Schedule` screen with professor names, `LAB` badge, live "Now" indicator, and period switcher.
2. **Exam Calendar & Agenda:** Monthly exam calendar showing marked dates, selected-day agenda, room/time details, and countdowns.
3. **Lab Optimizer Solutions:** Ranked conflict-free combinations (`0 Overlaps`, `Max Free Days`, `Most Compact`) with weekly mini-previews.
4. **Home Screen Widget:** Real Android launcher shot showcasing the Glance timeline widget (Today/Tomorrow toggle and scrollable gaps).
5. **Multi-Faculty Import Catalog:** Catalog view showing UCLM → ESI / ESII selection, or subject selection with live conflict indicator.
6. **Schedule Diff Preview:** Before-and-after change sheet (can be triggered on a debug build via **More → Developer Settings → Simulate Schedule Diff**).
7. **Subject Details:** Weekly mini-preview, attached exams, and Notes & File Attachments section.
8. **Themes & Personalization *(optional)*:** Theme picker showing Material You / Matcha / Blueberry / Grape palettes in Light and Dark mode.

### Tablet / Foldable Shots (2–3)

- Daily Timetable with navigation rail (`NavigationSuiteScaffold`).
- Exam Calendar / List view on wide screen.
- Lab Optimizer solutions side-by-side preview.
