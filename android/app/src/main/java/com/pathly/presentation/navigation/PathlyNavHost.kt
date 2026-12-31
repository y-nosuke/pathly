package com.pathly.presentation.navigation

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pathly.R
import com.pathly.presentation.common.MapRegisteredPlaces
import com.pathly.presentation.common.SwipeDismissSnackbarHost
import com.pathly.presentation.history.HistoryScreen
import com.pathly.presentation.history.SameFacilityReview
import com.pathly.presentation.history.StopReanalysis
import com.pathly.presentation.history.TrackDeletionSnackbarEffect
import com.pathly.presentation.history.TrackDeletionViewModel
import com.pathly.presentation.history.TrackDetailScreen
import com.pathly.presentation.history.TrackDetailViewModel
import com.pathly.presentation.history.TrackEditUi
import com.pathly.presentation.history.TrackStopActions
import com.pathly.presentation.history.photos.TrackPhotosUi
import com.pathly.presentation.history.photos.TrackPhotosViewModel
import com.pathly.presentation.places.AddPlaceRoute
import com.pathly.presentation.places.PlaceDetailRoute
import com.pathly.presentation.places.PlacesListRoute
import com.pathly.presentation.places.PlacesViewModel
import com.pathly.presentation.places.SearchAddRoute
import com.pathly.presentation.plans.PlanDetailRoute
import com.pathly.presentation.plans.PlanDetailViewModel
import com.pathly.presentation.plans.PlanHistoryRoute
import com.pathly.presentation.plans.PlanLeaveNoticeSnackbarEffect
import com.pathly.presentation.plans.PlanLeaveNoticeViewModel
import com.pathly.presentation.plans.PlanVersionRoute
import com.pathly.presentation.plans.PlansRoute
import com.pathly.presentation.plans.PlansViewModel
import com.pathly.presentation.settings.SettingsScreen
import com.pathly.presentation.tracking.TrackingScreen
import com.pathly.presentation.tracking.TrackingViewModel
import kotlin.uuid.Uuid

/** アプリ全体のルート定義。引数つきの route は生成用のヘルパー関数を用意する。 */
object Routes {
  const val TRACKING = "tracking"
  const val HISTORY = "history"
  const val SETTINGS = "settings"

  // 「場所」タブはネストグラフ。配下の 4 目的地で PlacesViewModel を共有する。
  const val PLACES_GRAPH = "places"
  const val PLACES_LIST = "places_list"
  const val PLACE_ADD = "place_add"
  const val PLACE_SEARCH = "place_search"
  const val PLACE_DETAIL = "place_detail/{placeId}"

  const val TRACK_DETAIL = "track_detail/{trackId}"

  // 「計画」タブはネストグラフ（一覧と詳細。詳細でもタブを選んだままにする）。
  const val PLANS_GRAPH = "plans"
  const val PLANS_LIST = "plans_list"
  const val PLAN_DETAIL = "plan_detail/{planId}?draftId={draftId}"

  /** 計画の詳細。[planId] が 0 なら新しい計画（[draftId] があれば、その下書きの続き）。 */
  fun planDetail(planId: Uuid, draftId: Uuid? = null) = "plan_detail/$planId" + (draftId?.let { "?draftId=$it" } ?: "")

  /** 計画の変更の履歴と版を見る（詳細の上に重ねる。詳細の ViewModel を使う）。 */
  const val PLAN_HISTORY = "plan_history"
  const val PLAN_VERSION = "plan_version/{versionId}"
  fun planVersion(versionId: Uuid) = "plan_version/$versionId"

  fun placeDetail(placeId: Uuid) = "place_detail/$placeId"
  fun trackDetail(trackId: Uuid) = "track_detail/$trackId"
}

/** ボトムナビの項目。route は選択判定・遷移に使う（「場所」はグラフ route）。 */
enum class BottomNavItem(
  val title: String,
  @param:DrawableRes val icon: Int,
  val route: String,
) {
  TRACKING("記録", R.drawable.ic_location_on, Routes.TRACKING),
  HISTORY("履歴", R.drawable.ic_list, Routes.HISTORY),
  PLACES("場所", R.drawable.ic_place, Routes.PLACES_GRAPH),
  PLANS("計画", R.drawable.ic_event_note, Routes.PLANS_GRAPH),
  SETTINGS("設定", R.drawable.ic_settings, Routes.SETTINGS),
}

@Composable
fun PathlyNavHost(
  trackingViewModel: TrackingViewModel,
  onRequestPermission: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentDestination = backStackEntry?.destination
  // 経路詳細（全画面）ではボトムバーを隠す。記録画面・経路詳細の上に開いた計画の詳細（重ねた計画の吹き出し・場所のシートの計画の行から）も同じく隠す
  // （タブで離れると記録タブの続きとして覚えられ、記録タブに戻ると計画の詳細が出てしまうため。戻るで元の画面へ）。
  // それ以外（各タブ配下の追加・検索・場所詳細を含む）は表示。
  val openedOverFullScreen = remember(backStackEntry) { navController.previousBackStackEntry?.destination?.route in setOf(Routes.TRACKING, Routes.TRACK_DETAIL) }
  val hideBottomBar = currentDestination?.route == Routes.TRACK_DETAIL ||
    (currentDestination?.route == Routes.PLAN_DETAIL && openedOverFullScreen)
  // 経路の削除の「取り消す」。経路詳細で消すと画面を戻るので、画面ではなくアプリ全体の器で出す。
  val snackbarHostState = remember { SnackbarHostState() }
  TrackDeletionSnackbarEffect(viewModel = hiltViewModel<TrackDeletionViewModel>(), snackbarHostState = snackbarHostState)
  // 計画の削除の「取り消す」・戻るときに残した下書きの「変更を捨てる」。詳細は一覧からも記録画面からも開くので、同じくアプリ全体の器で出す。
  val planLeaveNotice = hiltViewModel<PlanLeaveNoticeViewModel>()
  PlanLeaveNoticeSnackbarEffect(viewModel = planLeaveNotice, snackbarHostState = snackbarHostState)

  Scaffold(
    modifier = modifier.fillMaxSize(),
    snackbarHost = { SwipeDismissSnackbarHost(snackbarHostState) },
    bottomBar = {
      if (!hideBottomBar) {
        NavigationBar {
          BottomNavItem.entries.forEach { item ->
            val selected = currentDestination?.hierarchy?.any { it.route == item.route } == true
            NavigationBarItem(
              selected = selected,
              onClick = { navController.navigateToTab(item.route) },
              label = { Text(item.title) },
              icon = { Icon(painterResource(item.icon), contentDescription = item.title) },
            )
          }
        }
      }
    },
  ) { innerPadding ->
    NavHost(
      navController = navController,
      startDestination = Routes.TRACKING,
      // 上のステータスバー・下のタブ（またはナビゲーションバー）の分はここで空けたので、中の画面の
      // statusBarsPadding・navigationBarsPadding が同じ分をもう一度空けないよう、使ったことにする。
      modifier = Modifier
        .padding(innerPadding)
        .consumeWindowInsets(innerPadding),
      // 以前の手書き when ナビと同じく、遷移アニメーションは付けない（瞬時に切り替える）。
      enterTransition = { EnterTransition.None },
      exitTransition = { ExitTransition.None },
      popEnterTransition = { EnterTransition.None },
      popExitTransition = { ExitTransition.None },
    ) {
      composable(Routes.TRACKING) {
        CloseAppOnBack(isTracking = { trackingViewModel.recording.state.value.isTracking })
        TrackingScreen(
          onRequestPermission = onRequestPermission,
          onOpenTrack = { trackId -> navController.navigate(Routes.trackDetail(trackId)) },
          onOpenSettings = { navController.navigateToTab(Routes.SETTINGS) },
          // 重ねた計画の吹き出し・場所のシートの計画の行から、その計画の詳細を記録画面の上に開く（戻ると記録画面。経路詳細と同じ）。
          onOpenPlan = { planId, draftId -> navController.navigate(Routes.planDetail(planId, draftId)) },
          viewModel = trackingViewModel,
        )
      }

      composable(Routes.HISTORY) {
        BackToStartTab(navController)
        HistoryScreen(
          onTrackClick = { track -> navController.navigate(Routes.trackDetail(track.id)) },
        )
      }

      composable(Routes.SETTINGS) {
        BackToStartTab(navController)
        SettingsScreen()
      }

      placesGraph(navController)

      plansGraph(navController, planLeaveNotice)

      composable(
        route = Routes.TRACK_DETAIL,
        arguments = listOf(navArgument("trackId") { type = NavType.StringType }),
      ) { entry ->
        val trackId = entry.arguments?.getString("trackId")?.let(Uuid::parseOrNull) ?: return@composable
        TrackDetailRoute(
          trackId = trackId,
          onBack = { navController.popBackStack() },
          onOpenTrack = { id -> navController.navigate(Routes.trackDetail(id)) },
          onOpenPlan = { planId, draftId -> navController.navigate(Routes.planDetail(planId, draftId)) },
        )
      }
    }
  }
}

/** 「場所」タブのネストグラフ。配下の目的地は places グラフにスコープした PlacesViewModel を共有する。 */
private fun NavGraphBuilder.placesGraph(navController: NavController) {
  navigation(startDestination = Routes.PLACES_LIST, route = Routes.PLACES_GRAPH) {
    composable(Routes.PLACES_LIST) { entry ->
      BackToStartTab(navController)
      PlacesListRoute(
        viewModel = entry.sharedPlacesViewModel(navController),
        onAddByMap = { navController.navigate(Routes.PLACE_ADD) },
        onAddBySearch = { navController.navigate(Routes.PLACE_SEARCH) },
        onItemClick = { placeId -> navController.navigate(Routes.placeDetail(placeId)) },
        onOpenTrack = { trackId -> navController.navigate(Routes.trackDetail(trackId)) },
        onOpenPlan = { planId, draftId -> navController.navigate(Routes.planDetail(planId, draftId)) },
      )
    }

    composable(Routes.PLACE_ADD) { entry ->
      AddPlaceRoute(
        viewModel = entry.sharedPlacesViewModel(navController),
        onDone = { navController.popBackStack() },
        onOpenTrack = { trackId -> navController.navigate(Routes.trackDetail(trackId)) },
        onOpenPlan = { planId, draftId -> navController.navigate(Routes.planDetail(planId, draftId)) },
      )
    }

    composable(Routes.PLACE_SEARCH) { entry ->
      SearchAddRoute(
        viewModel = entry.sharedPlacesViewModel(navController),
        onDone = { navController.popBackStack() },
        onOpenTrack = { trackId -> navController.navigate(Routes.trackDetail(trackId)) },
        onOpenPlan = { planId, draftId -> navController.navigate(Routes.planDetail(planId, draftId)) },
      )
    }

    composable(
      route = Routes.PLACE_DETAIL,
      arguments = listOf(navArgument("placeId") { type = NavType.StringType }),
    ) { entry ->
      val placeId = entry.arguments?.getString("placeId")?.let(Uuid::parseOrNull) ?: return@composable
      PlaceDetailRoute(
        viewModel = entry.sharedPlacesViewModel(navController),
        placeId = placeId,
        onBack = { navController.popBackStack() },
        onOpenTrack = { trackId -> navController.navigate(Routes.trackDetail(trackId)) },
        onOpenPlan = { planId, draftId -> navController.navigate(Routes.planDetail(planId, draftId)) },
      )
    }
  }
}

/** 「計画」タブのネストグラフ（→ docs/specs/plans.md）。 */
private fun NavGraphBuilder.plansGraph(navController: NavController, leaveNotice: PlanLeaveNoticeViewModel) {
  navigation(startDestination = Routes.PLANS_LIST, route = Routes.PLANS_GRAPH) {
    composable(Routes.PLANS_LIST) {
      BackToStartTab(navController)
      PlansRoute(
        viewModel = hiltViewModel<PlansViewModel>(),
        onOpenPlan = { planId, draftId -> navController.navigate(Routes.planDetail(planId, draftId)) },
        onCreatePlan = { navController.navigate(Routes.planDetail(Uuid.NIL)) },
      )
    }

    composable(
      route = Routes.PLAN_DETAIL,
      arguments = listOf(
        navArgument(PlanDetailViewModel.ARG_PLAN_ID) { type = NavType.StringType },
        navArgument(PlanDetailViewModel.ARG_DRAFT_ID) {
          type = NavType.StringType
          nullable = true
          defaultValue = null
        },
      ),
    ) {
      // 戻るときに残した下書きの「変更を捨てる」を出している間に詳細を開いたら、引っ込める（開いた下書きを消さないように）。
      LaunchedEffect(Unit) { leaveNotice.detailOpened() }
      PlanDetailRoute(
        viewModel = hiltViewModel<PlanDetailViewModel>(),
        onBack = { navController.popBackStack() },
        onDeleted = { title, undoToken ->
          leaveNotice.deleted(title, undoToken)
          navController.popBackStack()
        },
        onDraftKept = { kept ->
          leaveNotice.draftKept(kept)
          navController.popBackStack()
        },
        onOpenPlace = { placeId -> navController.navigate(Routes.placeDetail(placeId)) },
        onOpenTrack = { trackId -> navController.navigate(Routes.trackDetail(trackId)) },
        onOpenHistory = { navController.navigate(Routes.PLAN_HISTORY) },
      )
    }

    composable(Routes.PLAN_HISTORY) { entry ->
      PlanHistoryRoute(
        viewModel = entry.planDetailViewModel(navController),
        onBack = { navController.popBackStack() },
        onOpenVersion = { navController.navigate(Routes.planVersion(it)) },
      )
    }

    composable(Routes.PLAN_VERSION, arguments = listOf(navArgument("versionId") { type = NavType.StringType })) { entry ->
      PlanVersionRoute(
        viewModel = entry.planDetailViewModel(navController),
        versionId = entry.arguments?.getString("versionId")?.let(Uuid::parseOrNull) ?: Uuid.NIL,
        onBack = { navController.popBackStack() },
        // 読み込んだら履歴の一覧も閉じて、詳細へ戻る。
        onEdited = { navController.popBackStack(Routes.PLAN_DETAIL, inclusive = false) },
      )
    }
  }
}

/** 履歴の一覧・版を見るで、下にある計画の詳細の ViewModel を使う（履歴を読み、版から編集を読み込むため）。 */
@Composable
private fun NavBackStackEntry.planDetailViewModel(navController: NavController): PlanDetailViewModel {
  val detailEntry = remember(this) { navController.getBackStackEntry(Routes.PLAN_DETAIL) }
  return hiltViewModel(detailEntry)
}

/**
 * 下のタブへ移る。タブごとに状態を保存・復元し、バックスタックを起点（記録タブ）まで畳む。
 * 離れたタブの画面（ViewModel・スクロール位置）は捨てずに取っておき、戻ったときに元の状態で出す。
 */
private fun NavController.navigateToTab(route: String) {
  navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
  }
}

/**
 * 記録タブ以外のタブの最初の画面で、戻るキーを「記録タブへ移る」にする。
 * 既定の戻るはこのタブの画面を保存せずに捨てるので、入り直すと絞り込みなどが初期状態に戻ってしまう。
 * タブを押したときと同じく状態を取っておく。画面の中のシートなど、後から登録された戻るの処理が先に効く。
 */
@Composable
private fun BackToStartTab(navController: NavController) {
  BackHandler { navController.navigateToTab(Routes.TRACKING) }
}

/**
 * 記録タブ（起点）の画面で、戻るキーを「画面を閉じる」にする（→ docs/specs/screens.md の冒頭）。
 * Android 12 からは既定の戻るでは画面が裏に回るだけで終わらず、開き直すと絞り込みなどが前のまま出るため。
 * 記録はサービスなので閉じても続く。止まったと思わないよう、記録中は短く知らせる。
 * 画面の中のシートなど、後から登録された戻るの処理が先に効く。
 */
@Composable
private fun CloseAppOnBack(isTracking: () -> Boolean) {
  val activity = LocalActivity.current
  BackHandler {
    if (activity == null) return@BackHandler
    if (isTracking()) {
      // 画面を閉じた後も出るよう、アプリの Context で出す。
      Toast.makeText(activity.applicationContext, "記録は続けています", Toast.LENGTH_SHORT).show()
    }
    activity.finish()
  }
}

/** places グラフのエントリにスコープした共有 PlacesViewModel を取得する。 */
@Composable
private fun NavBackStackEntry.sharedPlacesViewModel(navController: NavController): PlacesViewModel {
  val parentEntry = remember(this) { navController.getBackStackEntry(Routes.PLACES_GRAPH) }
  return hiltViewModel(parentEntry)
}

/** 経路詳細（track_detail）。trackId から自前でロードし、読み込み中はスピナーを出す。 */
@Composable
private fun TrackDetailRoute(
  trackId: Uuid,
  onBack: () -> Unit,
  // 場所シートの訪問履歴から、別のお出掛け（経路詳細）を開く。
  onOpenTrack: (trackId: Uuid) -> Unit,
  // 場所シートの「この場所を入れた計画」から、その計画の詳細を開く。
  onOpenPlan: (planId: Uuid, draftId: Uuid?) -> Unit = { _, _ -> },
) {
  val viewModel: TrackDetailViewModel = hiltViewModel()
  val photosViewModel: TrackPhotosViewModel = hiltViewModel()
  LaunchedEffect(trackId) {
    viewModel.load(trackId)
  }

  val displayTrack by viewModel.displayTrack.collectAsStateWithLifecycle()
  val track = displayTrack
  if (track == null || track.id != trackId) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      CircularProgressIndicator()
    }
    return
  }

  // 画面に出すのは、保存済みの経路と立ち寄りに下書きを当てた姿（→ adr/0081）。
  val preview by viewModel.preview.collectAsStateWithLifecycle()
  val draft by viewModel.draft.collectAsStateWithLifecycle()
  val currentStop by viewModel.currentStop.collectAsStateWithLifecycle()
  val addStopHereTarget by viewModel.addStopHereTarget.collectAsStateWithLifecycle()
  val unresolvedCount by viewModel.stopEdit.unresolvedCount.collectAsStateWithLifecycle()
  val message by viewModel.message.collectAsStateWithLifecycle()
  val reanalyzeCandidates by viewModel.reanalyzeCandidates.collectAsStateWithLifecycle()
  val registeredPlaces by viewModel.registeredPlaces.collectAsStateWithLifecycle()
  val showRegisteredPlaces by viewModel.showRegisteredPlaces.collectAsStateWithLifecycle()
  val mapPlaceFilter by viewModel.mapPlaceFilter.collectAsStateWithLifecycle()
  val sameFacilityPending by viewModel.stopEdit.sameFacilityPending.collectAsStateWithLifecycle()
  val sameFacilityDialogOpen by viewModel.stopEdit.sameFacilityDialogOpen.collectAsStateWithLifecycle()
  val stopWeather by viewModel.stopWeather.byStop.collectAsStateWithLifecycle()

  val photos by viewModel.photos.collectAsStateWithLifecycle()
  val photoCandidates by photosViewModel.candidates.collectAsStateWithLifecycle()
  val pickedPhotos by photosViewModel.picked.collectAsStateWithLifecycle()
  val showPhotosOnMap by photosViewModel.showOnMap.collectAsStateWithLifecycle()
  val addingPhotos by photosViewModel.adding.collectAsStateWithLifecycle()
  val photoMessage by photosViewModel.message.collectAsStateWithLifecycle()
  val originals by photosViewModel.originals.collectAsStateWithLifecycle()

  TrackDetailScreen(
    photos = TrackPhotosUi(
      showOnMap = showPhotosOnMap,
      onToggleShowOnMap = photosViewModel::toggleShowOnMap,
      photos = photos.orEmpty(),
      loaded = photos != null && photoCandidates.loaded,
      candidates = photoCandidates,
      picked = pickedPhotos,
      adding = addingPhotos,
      message = photoMessage,
      onMessageShown = photosViewModel::clearMessage,
      onRefresh = { photosViewModel.refreshCandidates(track.startTime.toInstant(), (track.endTime ?: track.startTime).toInstant()) },
      onPick = photosViewModel::pick,
      onPickedChecked = photosViewModel::onPickedChecked,
      onAddClosed = photosViewModel::clearPicked,
      onAdd = { selected, stopId ->
        photosViewModel.add(track.id, selected, stopId, viewModel.draftPhotos, viewModel.photoActions::add)
      },
      onSetStop = viewModel.photoActions::setStop,
      onInsert = viewModel.photoActions::insert,
      onRemove = viewModel.photoActions::remove,
      originals = originals,
      onShowOriginal = photosViewModel::showOriginal,
    ),
    track = preview?.applyTo(track) ?: track,
    onBackClick = onBack,
    stops = preview?.stops.orEmpty(),
    stopWeather = stopWeather,
    currentStop = currentStop,
    addStopHereTarget = addStopHereTarget,
    unresolvedCount = unresolvedCount,
    message = message,
    onMessageShown = viewModel::clearMessage,
    onRenameTrack = viewModel::renameTrack,
    onToggleFavorite = viewModel::toggleFavorite,
    onDeleteTrack = {
      // 消すのは「取り消す」を待ってから（スナックバーはアプリ全体の器が出す）。消す経路の画面は戻る（下書きは聞かずに捨てる）。
      viewModel.requestDeleteTrack()
      onBack()
    },
    edit = TrackEditUi(
      hasChanges = preview?.hasChanges == true,
      isSaving = draft.isSaving,
      canUndo = draft.canUndo,
      canRedo = draft.canRedo,
      wishlistFlags = preview?.wishlistFlags.orEmpty(),
      onSave = viewModel::saveEdits,
      onUndo = viewModel::undo,
      onRedo = viewModel::redo,
      onDiscard = viewModel::discardEdits,
    ),
    stopActions = viewModel.stopActions,
    reanalysis = StopReanalysis(
      candidates = reanalyzeCandidates,
      onStart = viewModel::reanalyze,
      onAdd = viewModel::addStops,
      onDismiss = viewModel::dismissReanalyze,
    ),
    sameFacility = viewModel.stopEdit.sameFacilityReview(sameFacilityPending, sameFacilityDialogOpen).copy(onOpen = viewModel::openSameFacility),
    mapPlaces = MapRegisteredPlaces(
      places = registeredPlaces,
      shown = showRegisteredPlaces,
      onToggle = viewModel::toggleShowRegisteredPlaces,
      filter = mapPlaceFilter,
      onFilterChange = viewModel::setMapPlaceFilter,
    ),
    placeEdit = viewModel.placeEdit,
    manualStop = viewModel.manualStop,
    onOpenTrack = onOpenTrack,
    onOpenPlan = onOpenPlan,
  )
}
