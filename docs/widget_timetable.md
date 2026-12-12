# Home screen timetable

The Glance list spans the first class through the last class of the selected weekday. Free time retains its scale of 20 dp per half hour. Each gap uses separate non-clickable list items of at most 30 minutes, including any fractional remainder. Only the header, class cards and empty-day prompt have actions. The launcher controls manual scrolling.

The title is the subject name, with the code as a fallback for missing names. At default font scale a 60-minute class uses compact text, a 90-minute class has one title line, and a 120-minute class can wrap onto two. The time range and optional group have their own line unless the height only allows one combined line. Glance truncates overflowing text at the end. Professors appear only in the app.

## Device checks

- Add two classes at 08:00 and 18:00. Resize the widget to a short height and drag up and down starting in the middle of the free interval. Verify that tapping a class still opens the app.
- Compare long names at 60, 90 and 120 minutes, including concurrent lab groups, light and dark themes, and enlarged system text.
- Navigate to a different day and return to today using the header. Check a day without classes.
