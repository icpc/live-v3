package org.icpclive.cds.api

import kotlinx.serialization.Serializable

/**
 * A point on the Earth surface.
 *
 * @param latitude Latitude in degrees, between -90 and 90.
 * @param longitude Longitude in degrees, between -180 and 180.
 */
@Serializable
public data class Location(
    val latitude: Double? = null,
    val longitude: Double? = null,
)

/**
 * A place of a team on the contest floor.
 *
 * @param x Team's x position in meters.
 * @param y Team's y position in meters.
 * @param rotation Team's rotation in degrees.
 */
@Serializable
public data class TeamLocation(
    val x: Double? = null,
    val y: Double? = null,
    val rotation: Double? = null,
)
