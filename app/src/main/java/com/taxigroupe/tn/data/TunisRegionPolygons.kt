package com.taxigroupe.tn.data

import com.taxigroupe.tn.data.model.Region

/**
 * Fallback si catalog.json absent.
 * En prod : polygones gouvernorats Tunis + Ariana depuis assets/catalog.json.
 */
object TunisRegionPolygons {
    val all: List<Region> = emptyList()
}
