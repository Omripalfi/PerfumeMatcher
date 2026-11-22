package com.example.perfumematcher;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;

import java.util.UUID;

/** מתחבר ל-Firebase מהקוד, ומכיל שני עזרים קטנים שכל המסכים משתמשים בהם. */
public class PerfumeApp extends Application {
    /** כל הבשמים שנטענו - משותף למסכים (מועדפים, בשמים דומים). */
    public static java.util.List<Perfume> all = new java.util.ArrayList<>();

    @Override
    public void onCreate() {
        super.onCreate();
        if (FirebaseApp.getApps(this).isEmpty()) {
            FirebaseApp.initializeApp(this, new FirebaseOptions.Builder()
                    .setApplicationId("1:1234567890:android:0123456789abcdef")
                    .setApiKey("AIzaSyPlaceholder-NotUsedByRealtimeDatabase0")
                    .setProjectId("perfumematcher")
                    .setDatabaseUrl("https://perfumematcher-default-rtdb.firebaseio.com")
                    .build());
        }
    }

    /** הנתיב ב-Firebase שבו נשמרים המועדפים של המכשיר הזה: users/{מזהה}/favorites */
    public static DatabaseReference favorites(Context c) {
        SharedPreferences sp = c.getSharedPreferences("prefs", MODE_PRIVATE);
        String id = sp.getString("uid", null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            sp.edit().putString("uid", id).apply();
        }
        return FirebaseDatabase.getInstance().getReference("users").child(id).child("favorites");
    }

    /** משאיר מקום לשורת הסטטוס, לסרגל הניווט ולמקלדת. */
    public static void fitInsets(View root) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }
}
