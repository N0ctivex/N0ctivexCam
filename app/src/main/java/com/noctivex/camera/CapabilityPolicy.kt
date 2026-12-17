package com.noctivex.camera

import kotlin.math.tan

/** Pure policy; hardware reports and session creation remain authoritative. */
object CapabilityPolicy {
    fun validCadence(fps:Int, lower:Int, upper:Int, durationNs:Long):Boolean {
        if(fps !in listOf(24,30,60) || upper!=fps || lower>upper || lower<=0) return false
        if(fps==24 && lower!=fps) return false
        if(durationNs<=0L) return true // FPS range reported; unknown duration must be tested by session
        return durationNs<=1_000_000_000.0/fps*1.015
    }
    fun nearHalf(mainAngle:Double,wideAngle:Double):Boolean {
        if(mainAngle<=0 || wideAngle<=mainAngle || wideAngle>=179) return false
        val ratio=tan(Math.toRadians(mainAngle/2))/tan(Math.toRadians(wideAngle/2))
        return ratio in 0.42..0.58
    }
}
