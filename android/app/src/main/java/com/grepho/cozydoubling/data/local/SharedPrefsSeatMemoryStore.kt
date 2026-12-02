package com.grepho.cozydoubling.data.local

import android.content.Context
import androidx.core.content.edit
import com.grepho.cozydoubling.core.cafe.SeatMemory
import com.grepho.cozydoubling.core.cafe.SeatMemoryStore

/** Remembers the chair count at the moment I pulled up mine, on this phone only. */
class SharedPrefsSeatMemoryStore(context: Context) : SeatMemoryStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): SeatMemory? {
        val hour = prefs.getLong(KEY_HOUR, 0L)
        if (hour == 0L) return null
        return SeatMemory(hourStartMs = hour, seatsWhenSaved = prefs.getInt(KEY_SEATS, 0))
    }

    override fun save(memory: SeatMemory?) {
        prefs.edit {
            if (memory == null) {
                remove(KEY_HOUR)
                remove(KEY_SEATS)
            } else {
                putLong(KEY_HOUR, memory.hourStartMs)
                putInt(KEY_SEATS, memory.seatsWhenSaved)
            }
        }
    }

    private companion object {
        const val PREFS_NAME = "cozy_long_table_seat"
        const val KEY_HOUR = "hour_start_ms"
        const val KEY_SEATS = "seats_when_saved"
    }
}
