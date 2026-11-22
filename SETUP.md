# PerfumeMatcher - הפעלה

## צעד חד-פעמי ב-Firebase: חוקי אבטחה
Firebase Console -> Realtime Database -> Rules -> מחק הכל והדבק את `firebase-database-rules.json` -> Publish.
(קריאה לכולם, כתיבה רק ל-`users` - שם נשמרים המועדפים.)

## הרצה
Android Studio -> File -> Open -> תיקיית PerfumeMatcher -> Sync -> Run.
בפעם הראשונה האפליקציה מורידה ~24 אלף בשמים (כמה שניות) ושומרת אותם במכשיר. אחר כך הכל מהיר.
אם הנתונים ב-Firebase משתנים ורוצים לטעון מחדש: Settings -> Apps -> PerfumeMatcher -> Storage -> Clear data.

## הקבצים (6 קבצי Java)
- PerfumeApp.java      - חיבור ל-Firebase + עזרים קטנים
- Perfume.java         - הבושם: נתונים, חישוב עונות/שעות מהאקורדים, בדיקת התאמה לפילטרים
- MainActivity.java    - טעינת הנתונים, חלונית הסינון (תווים לפי עדיפות, עונה, שעה, מין), רשימה, מועדפים
- PerfumeAdapter.java  - כרטיסי הרשימה (RecyclerView)
- DetailsActivity.java - מסך פרטי בושם (פסי עונות/שעה + בשמים דומים)
- FavoritesActivity.java - מסך המועדפים
