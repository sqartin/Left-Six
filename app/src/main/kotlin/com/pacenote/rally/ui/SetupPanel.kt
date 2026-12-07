package com.pacenote.rally.ui

/** Stepping through a short list and round again, for the arrows beside a value. */
object SetupPanel {
    fun wrap(value: Int, size: Int): Int = ((value % size) + size) % size
}
