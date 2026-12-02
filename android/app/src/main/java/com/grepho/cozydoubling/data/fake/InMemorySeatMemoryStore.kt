package com.grepho.cozydoubling.data.fake

import com.grepho.cozydoubling.core.cafe.SeatMemory
import com.grepho.cozydoubling.core.cafe.SeatMemoryStore

class InMemorySeatMemoryStore(private var memory: SeatMemory? = null) : SeatMemoryStore {
    override fun load(): SeatMemory? = memory
    override fun save(memory: SeatMemory?) {
        this.memory = memory
    }
}
