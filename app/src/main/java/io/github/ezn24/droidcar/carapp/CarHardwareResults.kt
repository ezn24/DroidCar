/*
 * Ported from AARE (https://github.com/prototux/AARE), licensed under the GNU General Public License v3.0
 * (same as DroidCar); see NOTICE. Modified for DroidCar: no vehicle data (a CarPlay head unit sends none), only the
 * phone's location and heading.
 */
package io.github.ezn24.droidcar.carapp

import android.location.Location
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.info.CarHardwareLocation
import androidx.car.app.hardware.info.Compass

/**
 * The Car App Library's CarInfo and CarSensors results. The library's contract: a result type answered with
 * "not supported" (null here) becomes its own "unimplemented" value in the app, which is what apps get for every
 * vehicle value (model, energy, speed, mileage, toll, accelerometer, gyroscope): DroidCar has no source for them.
 */
object CarHardwareResults {
    // ICarHardwareResultTypes (car-app-projected)
    const val MODEL = 1
    const val ENERGY_PROFILE = 2
    const val TOLL = 3
    const val ENERGY_LEVEL = 4
    const val SPEED = 5
    const val MILEAGE = 6
    const val EV_STATUS = 7
    const val ACCELEROMETER = 20
    const val COMPASS = 21
    const val GYROSCOPE = 22
    const val CAR_LOCATION = 23

    /** The result for [type], or null for "not supported". */
    fun build(
        type: Int,
        location: Location?,
        heading: Float?,
    ): Any? =
        when (type) {
            COMPASS -> heading?.let { Compass(CarValue(listOf(it), System.currentTimeMillis(), CarValue.STATUS_SUCCESS)) }
            CAR_LOCATION -> location?.let { CarHardwareLocation(CarValue(it, System.currentTimeMillis(), CarValue.STATUS_SUCCESS)) }
            else -> null
        }
}
