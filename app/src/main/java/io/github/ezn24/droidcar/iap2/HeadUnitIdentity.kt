package io.github.ezn24.droidcar.iap2

/**
 * Maker and model the last CarPlay head unit gave in its iAP2 identification (0x1D01 params 2 and 1, e.g. "DELPHI
 * MIB3"). CarPlay offers nothing closer to a car make; it is what the known-cars list and the one-tap report show as
 * the car's detail. Set before AirPlay starts, so a report after a failed connection has it too.
 */
object HeadUnitIdentity {
    @Volatile
    var last: String? = null
}
