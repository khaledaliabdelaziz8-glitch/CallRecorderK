package com.personal.callrecorder

import android.content.Intent

object MediaProjectionHolder {
    var resultCode: Int = 0
    var data: Intent? = null

    fun isReady(): Boolean = resultCode != 0 && data != null
}
