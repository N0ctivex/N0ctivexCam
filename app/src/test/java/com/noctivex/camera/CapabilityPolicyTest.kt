package com.noctivex.camera
import org.junit.Assert.*
import org.junit.Test
class CapabilityPolicyTest {
    @Test fun noInvented60Fps() { assertFalse(CapabilityPolicy.validCadence(60,30,60,16_666_667)); assertFalse(CapabilityPolicy.validCadence(60,60,60,33_333_333)); assertFalse(CapabilityPolicy.validCadence(60,60,60,0)); assertTrue(CapabilityPolicy.validCadence(60,60,60,16_666_667)) }
    @Test fun thirtyAndTwentyFour() { assertTrue(CapabilityPolicy.validCadence(30,15,30,33_333_333)); assertTrue(CapabilityPolicy.validCadence(24,24,24,41_666_667)); assertFalse(CapabilityPolicy.validCadence(24,15,24,41_666_667)) }
    @Test fun opticalRatio() { assertTrue(CapabilityPolicy.nearHalf(65.0,104.0)); assertFalse(CapabilityPolicy.nearHalf(65.0,65.0)); assertFalse(CapabilityPolicy.nearHalf(0.0,104.0)) }
}
