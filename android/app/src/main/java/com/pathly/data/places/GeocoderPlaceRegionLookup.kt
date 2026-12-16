package com.pathly.data.places

import android.content.Context
import android.location.Address
import android.location.Geocoder
import com.pathly.domain.gateway.PlaceRegionLookup
import com.pathly.domain.place.PlaceRegion
import com.pathly.domain.shared.Coordinate
import com.pathly.util.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 場所の地域（国・都道府県・市区町村）を、場所のアンカー座標から Geocoder で引く（→ adr/0029。[PlaceRegionLookup] の実装）。
 * Google の施設情報の住所は使わない。書くのは `ResolvePlaceRegionUseCase`（アウトボックスのワーカーから → adr/0074）。
 *
 * 値を揃えるため、端末の言語に依らず日本語で引く。住所・座標はログに出さない。
 */
@Singleton
class GeocoderPlaceRegionLookup @Inject constructor(
  @param:ApplicationContext private val context: Context,
) : PlaceRegionLookup {

  private val logger = Logger("GeocoderPlaceRegionLookup")

  private val geocoder: Geocoder? by lazy {
    if (Geocoder.isPresent()) {
      Geocoder(context, Locale.JAPAN)
    } else {
      logger.w("Geocoder is not available; place regions stay unknown")
      null
    }
  }

  override suspend fun lookup(at: Coordinate): PlaceRegionLookup.Result {
    val geocoder = geocoder ?: return PlaceRegionLookup.Result.Unavailable
    return try {
      // 住所が無い（海の上など）なら分からない地域として引いたことにする（引き直さない）。
      PlaceRegionLookup.Result.Found(geocoder.lookup(at.latitude, at.longitude)?.let(::regionOf) ?: PlaceRegion.UNKNOWN)
    } catch (e: IOException) {
      PlaceRegionLookup.Result.Failed
    }
  }

  /** 座標の住所を 1 件引く。見つからなければ null（海の上など）。通信の失敗は [IOException]。 */
  private suspend fun Geocoder.lookup(latitude: Double, longitude: Double): Address? = suspendCancellableCoroutine { cont ->
    getFromLocation(
      latitude,
      longitude,
      1,
      object : Geocoder.GeocodeListener {
        override fun onGeocode(addresses: MutableList<Address>) {
          if (cont.isActive) cont.resume(addresses.firstOrNull())
        }

        override fun onError(errorMessage: String?) {
          if (cont.isActive) cont.resumeWithException(IOException("Geocoder failed"))
        }
      },
    )
  }
}

/** 住所から地域を取り出す。国は `countryCode`、都道府県（海外は州など）は `adminArea`。 */
private fun regionOf(address: Address): PlaceRegion = PlaceRegion(
  countryCode = address.countryCode?.takeIf { it.isNotBlank() },
  prefecture = address.adminArea?.takeIf { it.isNotBlank() },
  city = cityOf(address),
)

/**
 * 住所から市区町村を取り出す。東京の区・市・町・村は `locality` に入る。郡の町村などで `locality` が無ければ
 * `subAdminArea` を使う。どちらも無ければ null。
 */
internal fun cityOf(address: Address): String? = cityOf(address.locality, address.subAdminArea)

internal fun cityOf(locality: String?, subAdminArea: String?): String? = locality?.takeIf { it.isNotBlank() } ?: subAdminArea?.takeIf { it.isNotBlank() }
