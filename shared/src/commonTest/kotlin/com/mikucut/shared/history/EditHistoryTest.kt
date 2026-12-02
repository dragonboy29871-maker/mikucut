package com.mikucut.shared.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EditHistoryTest {
    @Test fun executeUndoRedoAndNewBranch() {
        var value = 0
        val history = EditHistory()
        history.execute(object : EditCommand {
            override val label = "increment"
            override fun redo() { value++ }
            override fun undo() { value-- }
        })
        assertEquals(1, value)
        assertTrue(history.undo()); assertEquals(0, value)
        assertTrue(history.redo()); assertEquals(1, value)
        history.undo()
        history.execute(object : EditCommand {
            override val label = "set to five"
            override fun redo() { value = 5 }
            override fun undo() { value = 0 }
        })
        assertFalse(history.canRedo); assertEquals(5, value)
    }
}
