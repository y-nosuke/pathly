package com.pathly.architecture

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertFalse
import com.lemonappdev.konsist.api.verify.assertTrue
import org.junit.Assert
import org.junit.Test

/**
 * コードの約束（CLAUDE.md の「守ること」）を、アプリのソース（src/main）を読んで確かめる。
 * 落ちたときの文は Claude が読んで直すためのもの。直し方と、理由の書いてある docs を必ず添える
 * （→ docs/development/ai-practice.md の「止める段」、道具を選んだ理由は docs/adr/0071）。
 */
class ArchitectureTest {

  private val scope = Konsist.scopeFromProduction()
  private val files = scope.files

  private fun viewModels() = scope.classes().filter { cls -> cls.parents().any { it.name == "ViewModel" } }

  private fun filesIn(pkg: String) = files.filter { it.packagee?.name?.startsWith(pkg) == true }

  /** ソースが読めず対象が空だと、ほかの検査が何も見ずに通ってしまう。それを先に止める。 */
  @Test
  fun `検査の対象のソースが読めている`() {
    Assert.assertTrue("src/main の Kotlin ファイルが読めていない（${files.size} 件）", files.size > 100)
    Assert.assertTrue("presentation のファイルが読めていない", filesIn("com.pathly.presentation").isNotEmpty())
    Assert.assertTrue("domain のファイルが読めていない", filesIn("com.pathly.domain").isNotEmpty())
    Assert.assertTrue("ViewModel が見つからない", viewModels().size >= 10)
  }

  @Test
  fun `LiveData は使わない`() {
    files.assertFalse(
      additionalMessage = "状態は StateFlow で持つ（LiveData は使わない）。MutableStateFlow / StateFlow に置き換え、" +
        "画面では collectAsStateWithLifecycle で購読する（docs/designs/architecture.md の「データフロー」）",
    ) { file ->
      file.imports.any { imp ->
        imp.name == "androidx.lifecycle.*" ||
          imp.name.startsWith("androidx.compose.runtime.livedata.") ||
          (imp.name.startsWith("androidx.lifecycle.") && imp.name.contains("LiveData"))
      }
    }
  }

  @Test
  fun `android_util_Log を直に使わず Logger を通す`() {
    files
      .filterNot { "${it.packagee?.name}.${it.name}" in LOG_ALLOWED_FILES }
      .assertFalse(
        additionalMessage = "ログは com.pathly.util.Logger を通す（android.util.Log を直に使わない）。" +
          "private val logger = Logger(\"タグ\") にして logger.d / i / w / e で出す。" +
          "座標・住所・施設名はログに出さない（docs/designs/logging.md）",
      ) { file -> file.imports.any { it.name == "android.util.Log" || it.name == "android.util.*" } }
  }

  @Test
  fun `domain はほかの層に依存しない`() {
    filesIn("com.pathly.domain").assertFalse(
      additionalMessage = "domain は data・presentation・service・di を import しない（依存は domain に向く）。" +
        "要るものは domain にインターフェースを置き、data で実装して di/RepositoryModule の @Binds で差す" +
        "（docs/designs/architecture.md の「レイヤーと依存の向き」）",
    ) { file -> file.imports.any { imp -> OUTER_LAYERS.any { imp.name.startsWith(it) } } }
  }

  @Test
  fun `presentation は Service を直に触らない`() {
    filesIn("com.pathly.presentation").assertFalse(
      additionalMessage = "ViewModel・画面は Service を直に触らない。記録サービスの起動・バインドと端末の状態は " +
        "data/tracking/TrackingController を通す（docs/designs/architecture.md の「Service の Android 依存は data 層へ寄せる」）",
    ) { file -> file.imports.any { it.name.startsWith("com.pathly.service.") } }
  }

  @Test
  fun `presentation が data を直に使うのは決まった 3 つだけ`() {
    filesIn("com.pathly.presentation").assertFalse(
      additionalMessage = "presentation が data を直に使ってよいのは data.tracking.TrackingController・data.backup・" +
        "data.crash だけ（ADR-0048）。それ以外は domain にインターフェースを置き、di/RepositoryModule の @Binds で" +
        "実装を差す（docs/designs/architecture.md の「レイヤーと依存の向き」）",
    ) { file ->
      file.imports.any { imp ->
        imp.name.startsWith("com.pathly.data.") &&
          imp.name !in PRESENTATION_ALLOWED_DATA_CLASSES &&
          PRESENTATION_ALLOWED_DATA_PACKAGES.none { imp.name.startsWith(it) }
      }
    }
  }

  @Test
  fun `ViewModel には HiltViewModel を付ける`() {
    viewModels().assertTrue(
      additionalMessage = "ViewModel を継承するクラスには @HiltViewModel を付け、コンストラクタに @Inject を付ける。" +
        "画面では hiltViewModel() で受け取る（CLAUDE.md の「守ること」）",
    ) { cls -> cls.annotations.any { it.name == "HiltViewModel" } }
  }

  private companion object {
    /** android.util.Log を使ってよいファイル。Logger 自身と、WorkManager に Log の定数を渡す PathlyApplication。 */
    val LOG_ALLOWED_FILES = setOf("com.pathly.util.Logger", "com.pathly.PathlyApplication")

    val OUTER_LAYERS = listOf("com.pathly.data.", "com.pathly.presentation.", "com.pathly.service.", "com.pathly.di.")

    /** presentation が直に使ってよい data のもの（ADR-0048）。クラスは名前で、パッケージは中のもの全部。 */
    val PRESENTATION_ALLOWED_DATA_CLASSES = setOf("com.pathly.data.tracking.TrackingController")
    val PRESENTATION_ALLOWED_DATA_PACKAGES = listOf("com.pathly.data.backup.", "com.pathly.data.crash.")
  }
}
