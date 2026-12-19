package org.fossify.gallery.metadata.gps

import org.fossify.gallery.metadata.database.FavoriteLocationEntity

data class LocationCluster(
    val centerLat: Double,
    val centerLon: Double,
    val count: Int,
    val memberIndices: List<Int>
)

object LocationClusterer {

    fun findMatchingFavorite(
        lat: Double,
        lon: Double,
        favorites: List<FavoriteLocationEntity>
    ): FavoriteLocationEntity? {
        var best: FavoriteLocationEntity? = null
        var bestDist = Double.MAX_VALUE
        for (fav in favorites) {
            val d = CoordinateConverter.distanceMeters(lat, lon, fav.latitude, fav.longitude)
            if (d <= fav.matchRadiusMeters && d < bestDist) {
                best = fav
                bestDist = d
            }
        }
        return best
    }

    fun findDuplicateFavorites(
        favorites: List<FavoriteLocationEntity>,
        thresholdMeters: Double = 30.0
    ): List<Pair<FavoriteLocationEntity, FavoriteLocationEntity>> {
        val dups = mutableListOf<Pair<FavoriteLocationEntity, FavoriteLocationEntity>>()
        for (i in favorites.indices) {
            for (j in i + 1 until favorites.size) {
                val d = CoordinateConverter.distanceMeters(
                    favorites[i].latitude, favorites[i].longitude,
                    favorites[j].latitude, favorites[j].longitude
                )
                if (d <= thresholdMeters) {
                    dups.add(favorites[i] to favorites[j])
                }
            }
        }
        return dups
    }

    fun clusterPoints(
        points: List<Pair<Double, Double>>,
        radiusMeters: Double = 200.0
    ): List<LocationCluster> {
        val visited = BooleanArray(points.size)
        val clusters = mutableListOf<LocationCluster>()
        for (i in points.indices) {
            if (visited[i]) continue
            visited[i] = true
            val members = mutableListOf(i)
            var sumLat = points[i].first
            var sumLon = points[i].second
            for (j in i + 1 until points.size) {
                if (visited[j]) continue
                val d = CoordinateConverter.distanceMeters(points[i].first, points[i].second, points[j].first, points[j].second)
                if (d <= radiusMeters) {
                    visited[j] = true
                    members.add(j)
                    sumLat += points[j].first
                    sumLon += points[j].second
                }
            }
            clusters.add(LocationCluster(sumLat / members.size, sumLon / members.size, members.size, members))
        }
        return clusters.sortedByDescending { it.count }
    }
}
