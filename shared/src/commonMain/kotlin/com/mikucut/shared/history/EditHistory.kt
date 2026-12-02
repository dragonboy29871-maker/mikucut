package com.mikucut.shared.history

/** Generic command history. Commands must be deterministic and safe to execute more than once only when documented. */
interface EditCommand {
    val label: String
    fun redo()
    fun undo()
}

class EditHistory(private val capacity: Int = 200) {
    private val undoCommands = mutableListOf<EditCommand>()
    private val redoCommands = mutableListOf<EditCommand>()
    init { require(capacity > 0) }
    val canUndo: Boolean get() = undoCommands.isNotEmpty()
    val canRedo: Boolean get() = redoCommands.isNotEmpty()
    val undoLabel: String? get() = undoCommands.lastOrNull()?.label
    val redoLabel: String? get() = redoCommands.lastOrNull()?.label

    fun execute(command: EditCommand) {
        command.redo()
        undoCommands.add(command)
        if (undoCommands.size > capacity) undoCommands.removeAt(0)
        redoCommands.clear()
    }
    fun undo(): Boolean {
        val command = undoCommands.removeLastOrNull() ?: return false
        command.undo(); redoCommands.add(command); return true
    }
    fun redo(): Boolean {
        val command = redoCommands.removeLastOrNull() ?: return false
        command.redo(); undoCommands.add(command)
        if (undoCommands.size > capacity) undoCommands.removeAt(0)
        return true
    }
    fun clear() { undoCommands.clear(); redoCommands.clear() }
}
