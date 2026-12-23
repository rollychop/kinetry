# PackOpenHelper opens food packs with NO_LOCALIZED_COLLATORS and wraps them in androidx.sqlite's own
# SupportSQLiteDatabase, found by reflection (the class is internal). Keep it and that constructor.
-keep class androidx.sqlite.db.framework.FrameworkSQLiteDatabase {
    <init>(android.database.sqlite.SQLiteDatabase);
}
