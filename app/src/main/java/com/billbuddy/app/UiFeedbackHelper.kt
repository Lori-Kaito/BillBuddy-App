package com.billbuddy.app

import android.view.View
import androidx.core.content.ContextCompat
import com.google.android.material.snackbar.Snackbar

object UiFeedbackHelper {
    fun showSuccess(anchorView: View, message: String) {
        Snackbar.make(anchorView, "✓ $message", Snackbar.LENGTH_SHORT)
            .setBackgroundTint(ContextCompat.getColor(anchorView.context, R.color.colorAccent))
            .setTextColor(android.graphics.Color.WHITE)
            .show()
    }

    fun showInfo(anchorView: View, message: String) {
        Snackbar.make(anchorView, message, Snackbar.LENGTH_SHORT)
            .setBackgroundTint(ContextCompat.getColor(anchorView.context, R.color.colorPrimary))
            .setTextColor(android.graphics.Color.WHITE)
            .show()
    }
}