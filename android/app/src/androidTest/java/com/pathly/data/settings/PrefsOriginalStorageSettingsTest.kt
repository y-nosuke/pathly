package com.pathly.data.settings

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pathly.domain.settings.OriginalStorageConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** 実物の Android Keystore で、シークレットを暗号化して持てることを確かめる。 */
@RunWith(AndroidJUnit4::class)
class PrefsOriginalStorageSettingsTest {

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val prefs = context.getSharedPreferences(PrefsOriginalStorageSettings.PREFS_NAME, Context.MODE_PRIVATE)
  private val config = OriginalStorageConfig("https://a.example.com", "photos", "key-id", "very-secret-value")

  private fun settings() = PrefsOriginalStorageSettings(context, KeystoreSecretCipher())

  @After
  fun tearDown() = settings().clear()

  @Test
  fun `保存した鍵は読み直せて、シークレットは平文で残らない`() {
    settings().save(config)

    assertEquals(config, settings().config.value)
    assertFalse(prefs.all.values.any { it.toString().contains(config.secretAccessKey) })
  }

  @Test
  fun `削除すると未設定になる`() {
    val settings = settings()
    settings.save(config)

    settings.clear()

    assertNull(settings.config.value)
    assertNull(settings().config.value)
  }

  @Test
  fun `読めないシークレットは未設定と同じ`() {
    settings().save(config)
    prefs.edit().putString("secret_access_key", "broken").commit()

    assertNull(settings().config.value)
  }
}
