package com.aaqib.baton

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val label = TextView(this).apply {
            text = "Baton — Phase 0 Ready\n\n" +
                "Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
                "Package: $packageName"
            textSize = 20f
            setTextColor(Color.parseColor("#F5A623"))
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0E1117"))
            setPadding(48, 48, 48, 48)
        }
        setContentView(label)
    }
}
