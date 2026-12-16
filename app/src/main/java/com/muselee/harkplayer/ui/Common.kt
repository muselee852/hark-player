package com.muselee.harkplayer.ui

import android.content.Context
import android.widget.Toast

internal fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
