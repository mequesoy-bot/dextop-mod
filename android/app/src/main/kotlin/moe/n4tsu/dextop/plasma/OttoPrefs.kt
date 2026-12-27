package moe.n4tsu.dextop.plasma

import android.content.Context

/** Where OttoDex keeps its options; the settings backup includes this file. */
internal fun ottoPrefs(context: Context) = context.getSharedPreferences("dextop_book", Context.MODE_PRIVATE)
