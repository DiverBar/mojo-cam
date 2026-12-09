// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** Words shown after "Forget" (this camera, or away access): did the home computer also remove this phone? */
const val FORGOT_BOTH = "Done. This phone was also removed from the home computer."
const val FORGET_UNREACHABLE = "Couldn't reach the home computer, so this phone is still allowed there. " +
    "Forget now and ask your helper to remove it, or wait until you're home and try again."
const val FORGET_NOW_BUTTON = "Forget now"
const val FORGET_WAIT_BUTTON = "Wait"
/** Shown while the home computer is asked (can take ~20 s). */
const val FORGET_WAIT = "Telling the home computer…"
/** For older codes without a home-computer section: the phone can't remove itself there. */
const val FORGET_OLD_CODE = "Away access forgotten on this phone. Ask your helper to remove it on the home computer too."

/** [reached]: the home computer answered "Forget me"; [hasSection]: the code had a home-computer section at all. */
fun forgetMessage(reached: Boolean, hasSection: Boolean): String = when {
    !hasSection -> FORGET_OLD_CODE
    reached -> FORGOT_BOTH
    else -> FORGET_UNREACHABLE
}
