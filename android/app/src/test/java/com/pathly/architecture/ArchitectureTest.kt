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
        "要るものは domain にインターフェースを置き、data で実装して di/DomainBindingsModule の @Binds で差す" +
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
        "data.crash だけ（ADR-0048）。それ以外は domain にインターフェースを置き、di/DomainBindingsModule の @Binds で" +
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
  fun `Repository は集約の Repository だけ`() {
    scope.interfaces().filter { it.name.endsWith("Repository") }.assertTrue(
      additionalMessage = "`〜Repository` は集約の Repository（load・save だけ）の名前で、集約のパッケージ（domain の place・track・plan・recording）に置く" +
        "（土台の AggregateRepository・IdIssuingRepository は domain.shared）。画面の読み出しは domain/query の `〜Queries`、" +
        "外への通信は domain/gateway、設定は domain/settings に置く（docs/designs/domain-model.md の「domain のパッケージ構成」）",
    ) { it.packagee?.name in AGGREGATE_PACKAGES + "com.pathly.domain.shared" }
  }

  @Test
  fun `presentation は集約の Repository を使わない`() {
    filesIn("com.pathly.presentation").assertFalse(
      additionalMessage = "画面と ViewModel は集約の Repository を使わない。読み出しは domain/query の `〜Queries`、" +
        "書き込みはアプリケーションサービス（domain/usecase の `〜UseCase`）を通す（docs/designs/domain-model.md の「書き込みと読み出しの流れ」）",
    ) { file ->
      file.imports.any { imp -> AGGREGATE_PACKAGES.any { imp.name.startsWith("$it.") } && imp.name.endsWith("Repository") }
    }
  }

  @Test
  fun `集約とポリシーは外へ通信しない`() {
    (AGGREGATE_PACKAGES + "com.pathly.domain.policy").flatMap { filesIn(it) }.assertFalse(
      additionalMessage = "集約とポリシーは Unit of Work の中で動くので、domain/gateway（Places などへの通信）を使わない" +
        "（ロックを持ったまま通信しない → ADR-0067）。要る値はアプリケーションサービスが Unit of Work に入る前に引いて渡すか、" +
        "アウトボックスで後で引く（docs/designs/domain-model.md の「Unit of Work」）",
    ) { file -> file.imports.any { it.name.startsWith("com.pathly.domain.gateway.") } }
  }

  @Test
  fun `domain に寄せ集めのパッケージ model を置かない`() {
    Assert.assertTrue(
      "domain/model は置かない。型は性質で置き場を決める: 読み出しの形とその上の計算は domain/query、1 つの集約だけのものはその集約、" +
        "集約をまたぐものは domain/shared、通信の戻り値は domain/gateway、設定は domain/settings、アプリケーションサービスの入出力は domain/usecase、" +
        "画面でしか使わないものは presentation（docs/designs/domain-model.md の「domain のパッケージ構成」）: " +
        filesIn("com.pathly.domain.model").map { it.path.substringAfterLast("/") },
      filesIn("com.pathly.domain.model").isEmpty(),
    )
  }

  @Test
  fun `集約と同じ名前の型をほかのパッケージに置かない`() {
    val inAggregates = AGGREGATE_PACKAGES.flatMap { pkg -> topLevelTypesIn(pkg) }.map { it.second }.toSet()
    Assert.assertTrue("集約のパッケージの型が読めていない", "Place" in inAggregates && "Stop" in inAggregates)
    val clashes = topLevelTypesIn("com.pathly").filter { (pkg, name) -> name in inAggregates && AGGREGATE_PACKAGES.none { pkg == it } }
    Assert.assertTrue(
      "集約のパッケージの型と同じ名前の型がある（import を取り違えやすい）。読み出しの形なら `〜View`（PlaceView・PlanView など）、" +
        "ほかは役割の分かる名前にする（docs/designs/domain-model.md の「名付け」）: $clashes",
      clashes.isEmpty(),
    )
  }

  @Test
  fun `集約はほかの集約のパッケージを使わない`() {
    AGGREGATE_PACKAGES.forEach { pkg ->
      val others = AGGREGATE_PACKAGES - pkg
      filesIn(pkg).assertFalse(
        additionalMessage = "集約のパッケージには、その集約だけが使う値・計算を置く。2 つ以上の集約が使う型は domain/shared へ移し、" +
          "集約どうしは id とイベントでつなぐ（docs/designs/domain-model.md の「domain のパッケージ構成」・ADR-0076）",
      ) { file -> file.imports.any { imp -> others.any { imp.name.startsWith("$it.") } } }
    }
  }

  @Test
  fun `集約は読み出しの型を使わない`() {
    AGGREGATE_PACKAGES.flatMap { filesIn(it) }.assertFalse(
      additionalMessage = "集約のパッケージは domain/query の読み出しの形（`〜View` など）を使わない。集約の判断に要る値・決まりは集約のパッケージか " +
        "domain/shared に置く（`〜Queries` の interface で引くのはよい → ADR-0073 の PlaceAllocation）" +
        "（docs/designs/domain-model.md の「domain のパッケージ構成」）",
    ) { file -> file.imports.any { it.name.startsWith("com.pathly.domain.query.") && !it.name.endsWith("Queries") } }
  }

  @Test
  fun `アプリケーションサービスは読み出しの形を引数に取らない`() {
    val wrong = filesIn("com.pathly.domain.usecase").flatMap { file ->
      val readModels = file.imports.map { it.name }
        .filter { it.startsWith("com.pathly.domain.query.") && !it.endsWith("Queries") }
        .map { it.substringAfterLast('.') }
        .toSet() - READ_MODELS_ALLOWED_AS_PARAMETERS
      file.functions(includeNested = true).flatMap { fn ->
        fn.parameters
          // 条件を受け取る関数の型（`(RegisteredPlace) -> Boolean`）は、読み出しの形を書き込みに使うものではない。
          .filterNot { "->" in it.type.text }
          .filter { param -> readModels.any { Regex("\\b$it\\b").containsMatchIn(param.type.text) } }
          .map { "${file.name}.${fn.name}(${it.name}: ${it.type.text})" }
      }
    }
    Assert.assertTrue(
      "アプリケーションサービスは domain/query の読み出しの形を引数に取らない。id と、集約の中身（PlanContent）か変えたこと" +
        "（PlaceChanges・TrackEdit）で受け取り、画面の側で作って渡す（docs/designs/domain-model.md・ADR-0094）: $wrong",
      wrong.isEmpty(),
    )
  }

  @Test
  fun `クエリのメソッド名は observe か load で始める`() {
    val wrong = scope.interfaces()
      .filter { it.packagee?.name == "com.pathly.domain.query" && it.name.endsWith("Queries") }
      .flatMap { q -> q.functions().map { fn -> q.name to fn } }
      .filterNot { (_, fn) ->
        val returnsFlow = fn.returnType?.text?.startsWith("Flow<") == true
        if (returnsFlow) fn.name.startsWith("observe") else QUERY_LOAD_PREFIXES.any { fn.name.startsWith(it) }
      }
      .map { (q, fn) -> "$q.${fn.name}" }
    Assert.assertTrue(
      "クエリのメソッド名: Flow を返すものは `observe〜`、suspend で 1 回引くものは `load〜`（真偽は `has〜`・`is〜`）" +
        "（docs/designs/domain-model.md の「名付け」）: $wrong",
      wrong.isEmpty(),
    )
  }

  /** パッケージ [pkg] の下のトップレベルの型（パッケージ, 名前）。 */
  private fun topLevelTypesIn(pkg: String): List<Pair<String, String>> = filesIn(pkg).flatMap { file ->
    val p = file.packagee?.name.orEmpty()
    file.classes(includeNested = false).map { p to it.name } +
      file.interfaces(includeNested = false).map { p to it.name } +
      file.objects(includeNested = false).map { p to it.name }
  }

  @Test
  fun `ViewModel には HiltViewModel を付ける`() {
    viewModels().assertTrue(
      additionalMessage = "ViewModel を継承するクラスには @HiltViewModel を付け、コンストラクタに @Inject を付ける。" +
        "画面では hiltViewModel() で受け取る（CLAUDE.md の「守ること」）",
    ) { cls -> cls.annotations.any { it.name == "HiltViewModel" } }
  }

  @Test
  fun `ViewModel は上限の行数まで`() {
    val over = viewModels().map { "${it.containingFile.name}/${it.name}" to linesOf(it.text) }.filter { (_, lines) -> lines > VIEW_MODEL_MAX_LINES }
    assertWithinLimit(
      over,
      LARGE_VIEW_MODELS,
      "ViewModel のクラスは $VIEW_MODEL_MAX_LINES 行まで。超えたら、まとまり（状態と、それを変える操作）をホルダーのクラスに出し、" +
        "ViewModel が組み立てて公開する（PlanDetailViewModel の PlanStatusActions・PlanHistoryActions のように）。編集の決まりは" +
        "状態のクラスの関数にする（PlanEditState）。docs/designs/architecture.md の「画面の中のまとまりはホルダーに分ける」",
    )
  }

  @Test
  fun `Composable の関数は上限の行数まで`() {
    val over = scope.functions(includeNested = true)
      .filter { fn -> fn.annotations.any { it.name == "Composable" } }
      .map { "${it.containingFile.name}/${it.name}" to linesOf(it.text) }
      .filter { (_, lines) -> lines > COMPOSABLE_MAX_LINES }
    assertWithinLimit(
      over,
      LARGE_COMPOSABLES,
      "@Composable の関数は $COMPOSABLE_MAX_LINES 行まで。超えたら、画面の中だけの状態を 1 つのクラスに持ち（TrackDetailScreenState）、" +
        "地図・ボタン列・シート・帯・ダイアログをまとまりごとの関数やファイルに分ける。docs/designs/architecture.md の「画面の中のまとまりはホルダーに分ける」",
    )
  }

  /**
   * 宣言の行数。先頭の KDoc・注釈・空行は数えず、`fun`・`class` の行から数える
   * （Konsist の text が KDoc を含むかに左右されないように）。
   */
  private fun linesOf(text: String): Int = text.lines().dropWhile { line ->
    val t = line.trim()
    t.isEmpty() || t.startsWith("/**") || t.startsWith("*") || t.startsWith("@")
  }.size

  /**
   * 上限を超えたものが例外の表 [allowed] にだけあるか。表にあるのに上限の内に収まったものは、表から外すよう求める
   * （例外は減らす方向にだけ動かす）。
   */
  private fun assertWithinLimit(over: List<Pair<String, Int>>, allowed: Set<String>, howToFix: String) {
    val newlyOver = over.filter { (name, _) -> name !in allowed }
    Assert.assertTrue(
      "上限を超えた: ${newlyOver.joinToString { (name, lines) -> "$name（$lines 行）" }}。$howToFix。" +
        "例外の表に足して通すことはしない（表は減らす方向にだけ動かす）",
      newlyOver.isEmpty(),
    )
    val fixed = allowed - over.map { it.first }.toSet()
    Assert.assertTrue(
      "上限の内に収まったので、ArchitectureTest の例外の表から外す: ${fixed.joinToString()}",
      fixed.isEmpty(),
    )
  }

  private companion object {
    /** android.util.Log を使ってよいファイル。Logger 自身と、WorkManager に Log の定数を渡す PathlyApplication。 */
    val LOG_ALLOWED_FILES = setOf("com.pathly.util.Logger", "com.pathly.PathlyApplication")

    /** 集約のパッケージ（集約・その Repository・イベント → docs/designs/domain-model.md）。 */
    val AGGREGATE_PACKAGES = listOf("com.pathly.domain.place", "com.pathly.domain.track", "com.pathly.domain.plan", "com.pathly.domain.recording")

    /** アプリケーションサービスの引数に取ってよい domain/query の型。書く中身でなく、保存の前に自分で引いた判断の材料を、保存の後に比べるために受け取るもの。 */
    val READ_MODELS_ALLOWED_AS_PARAMETERS = setOf("PlanCompletionCheck")

    /** クエリの Flow でないメソッドの名前の頭。 */
    val QUERY_LOAD_PREFIXES = listOf("load", "has", "is")

    val OUTER_LAYERS = listOf("com.pathly.data.", "com.pathly.presentation.", "com.pathly.service.", "com.pathly.di.")

    /** presentation が直に使ってよい data のもの（ADR-0048）。クラスは名前で、パッケージは中のもの全部。 */
    val PRESENTATION_ALLOWED_DATA_CLASSES = setOf("com.pathly.data.tracking.TrackingController")
    val PRESENTATION_ALLOWED_DATA_PACKAGES = listOf("com.pathly.data.backup.", "com.pathly.data.crash.")

    /** ViewModel のクラスの行数の上限（→ docs/designs/architecture.md の「画面の中のまとまりはホルダーに分ける」）。 */
    const val VIEW_MODEL_MAX_LINES = 400

    /** @Composable の関数の行数の上限。 */
    const val COMPOSABLE_MAX_LINES = 300

    /** 上限を超えている ViewModel（「ファイル名/クラス名」。分けるまでの例外。減らす方向にだけ動かす）。 */
    val LARGE_VIEW_MODELS = emptySet<String>()

    /** 上限を超えている @Composable の関数（「ファイル名/関数名」。分けるまでの例外。減らす方向にだけ動かす）。 */
    val LARGE_COMPOSABLES = emptySet<String>()
  }
}
