// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ByteRangesTest {
    @Test fun wholeFileNeedsNoRange() = assertNull(rangeHeader(0, UNSET))
    @Test fun fromAnOffsetToTheEnd() = assertEquals("bytes=10-", rangeHeader(10, UNSET))
    @Test fun aFixedSlice() = assertEquals("bytes=10-14", rangeHeader(10, 5))
}
