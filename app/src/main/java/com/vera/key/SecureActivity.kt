package com.vera.key

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.content.Context
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout

open class SecureActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Appearance.context(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Palette.load(this)
        secureWindow()
    }

    override fun setContentView(view: View) {
        val safe = FrameLayout(this).apply {
            setBackgroundColor(Palette.BG)
            // Vault text must not enter Android's saved view hierarchy.
            isSaveFromParentEnabled = false
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        if (Build.VERSION.SDK_INT >= 30) {
            safe.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
                insets
            }
        }
        super.setContentView(safe)
        safe.requestApplyInsets()
    }

    override fun onResume() {
        super.onResume()
        if (this !is MainActivity && VaultStorage.isInitialized(this) && !VaultSession.isUnlocked()) {
            VaultRepository.clear()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
    }

    override fun onStop() {
        AppDialog.dismissFor(this)
        super.onStop()
    }
}
