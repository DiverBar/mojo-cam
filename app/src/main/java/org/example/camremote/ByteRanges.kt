// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** "Length not known" — the same value as Media3's C.LENGTH_UNSET. */
const val UNSET = -1L

/** The HTTP Range header asking for [length] bytes from [position] (to the end if UNSET); null for the whole file. */
fun rangeHeader(position: Long, length: Long): String? = when {
    position == 0L && length == UNSET -> null
    length == UNSET -> "bytes=$position-"
    else -> "bytes=$position-${position + length - 1}"
}
