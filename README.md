<p align="center">
  <img src=".github/assets/ic_app_logo.svg" alt="ClemenTime Logo" width="128" height="128" />
</p>

<h1 align="center">Clemen<span style="color: #FF7A00;">Time</span></h1>

<p align="center">
  A modern, privacy-first university timetable, exam calendar, and lab optimizer for Android.
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.marcoslorcar.clementime"><img src="https://img.shields.io/badge/Google_Play-ClemenTime-414141?logo=google-play&logoColor=white" alt="Get it on Google Play"></a>
  <a href="https://github.com/marcoslorcar/ClemenTime/releases"><img src="https://img.shields.io/github/v/release/marcoslorcar/ClemenTime?logo=github" alt="GitHub Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL_v3-orange.svg" alt="License: GPL v3"></a>
  <a href="https://ko-fi.com/marcoslorocarrasco"><img src="https://img.shields.io/badge/Ko--fi-Support-FF5E5B.svg?logo=ko-fi&logoColor=white" alt="Support on Ko-fi"></a>
</p>

---

## About

**ClemenTime** helps university students organize classes, optimize lab and practice group selections, and keep track of exams in a clean, ad-free interface built entirely with Jetpack Compose and Material 3.

Import official timetables and exam calendars directly from supported faculties — currently **ESI (Ciudad Real)** and **ESII (Albacete)** at **UCLM** — import custom JSON schedules, or build your own timetable from scratch for any university or school.

## Download

ClemenTime is available on Google Play and GitHub Releases:

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.marcoslorcar.clementime">
    <img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80">
  </a>
</p>

You can also download the latest APK directly from [GitHub Releases](https://github.com/marcoslorcar/ClemenTime/releases).

To verify a downloaded APK's integrity and build provenance, download both the APK and `SHA256SUMS.txt` from the release page and run:

```bash
sha256sum --ignore-missing -c SHA256SUMS.txt
gh attestation verify ClemenTime-<version>.apk -R MarcosLorCar/ClemenTime
```

`SHA256SUMS.txt` also covers the Google Play AAB from workflow artifacts, which can be verified with `gh attestation verify ClemenTime-<version>.aab -R MarcosLorCar/ClemenTime`.

## Features

* **Timetable Management & Flexible Periods:** Daily and weekly schedule views with professor names, customizable timetable hours, a live "Now" indicator, and flexible academic periods (annual, semesters, trimesters, quarters, or up to 8 custom periods).
* **Smart Lab & Subgroup Optimizer:** Pin mandatory groups, ignore classes you skip, and automatically compute conflict-free lab combinations ranked by maximum free days or compactness, with instant weekly previews.
* **Exam Calendar & Agenda:** Track official synced faculty exams or add manual midterms and finals in Calendar and List views, with room/time details, countdowns, same-day conflict alerts, and high-contrast calendar mode.
* **Multi-Faculty Catalog & Official Updates:** Import official schedules from supported faculties, load custom JSON files, or create subjects manually. Opt in to instant push alerts (FCM) with a before-and-after diff preview that protects your local edits, notes, and files.
* **Home Screen Widget:** Glanceable timeline widget showing today's or tomorrow's classes with dynamic centering and scrollable gaps.
* **Notes & File Attachments:** Keep subject notes, links, and local files organized inside each subject.
* **Material You & Adaptive Layouts:** Material 3 dynamic color plus 5 curated color palettes, Light/Dark modes, high-contrast cards, English/Spanish localization, and native scaling for phones, foldables, and tablets.
* **Export & Portability:** Export your full academic schedule to `.ics` (Google Calendar, Outlook, Apple Calendar) or save and restore complete JSON backups.
* **Privacy First & Open Source:** No account creation, no analytics tracking, and no ads. Choose **Online Services** for official schedule sync or **Fully Offline** mode for zero background network activity.

<img width="1024" height="500" alt="funciones" src="https://github.com/user-attachments/assets/981c55ea-2051-45f4-aab5-9c04ce1eb973" />

## Adding Your Faculty

Want official schedule and exam support for your university or faculty?

* **Request it:** [Open a GitHub Issue](https://github.com/MarcosLorCar/ClemenTime/issues/new) with your university/faculty name and a link to its public timetable or exam calendar.
* **Contribute an adapter:** Developers can add a new faculty directly via the [Modular Schedule Pipeline Guide](docs/modular_schedule_pipeline.md).

## Support & Contribution

If you find ClemenTime helpful and would like to support its ongoing development, consider buying me a coffee:

<p align="center">
  <a href="https://ko-fi.com/marcoslorocarrasco">
    <img src="https://ko-fi.com/img/githubbutton_sm.svg" alt="ko-fi" height="36">
  </a>
</p>

Contributions, bug reports, and feature requests are always welcome via GitHub Issues and Pull Requests.

## License

```text
Copyright (C) 2026 Marcos Loro Carrasco

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program. If not, see https://www.gnu.org/licenses/.
```
