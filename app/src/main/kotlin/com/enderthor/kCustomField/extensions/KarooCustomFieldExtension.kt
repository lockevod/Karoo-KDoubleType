package com.enderthor.kCustomField.extensions

import android.content.Context

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore

import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.models.OnNavigationState
import com.enderthor.kCustomField.datatype.carouselRetryDelayMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

import com.enderthor.kCustomField.BuildConfig
import com.enderthor.kCustomField.datatype.BellActionDataType
import com.enderthor.kCustomField.datatype.CustomCarouselType
import com.enderthor.kCustomField.datatype.CustomClimbProfileType
import com.enderthor.kCustomField.datatype.CustomClimbType
import com.enderthor.kCustomField.datatype.CustomGraphicType
import com.enderthor.kCustomField.datatype.CustomDoubleType
import com.enderthor.kCustomField.datatype.CustomSextupleType
import com.enderthor.kCustomField.datatype.CustomTripleType
import com.enderthor.kCustomField.datatype.CustomRollingType
import com.enderthor.kCustomField.datatype.CarouselTapReceiver
import com.enderthor.kCustomField.datatype.RouteTracker
import com.enderthor.kCustomField.datatype.carouselForAction
import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.datatype.SinkView
import com.enderthor.kCustomField.datatype.VisiblePage
import com.enderthor.kCustomField.datatype.coupling.retrying
import kotlinx.coroutines.flow.onCompletion
import com.enderthor.kCustomField.datatype.coupling.CouplingRunner
import com.enderthor.kCustomField.manager.LogUploader
import com.enderthor.kCustomField.manager.UpdateChecker


import timber.log.Timber
import java.io.File

// Sin corruptionHandler, un kill del proceso a mitad de un edit{} deja settings.preferences_pb
// ilegible y DataStore relanza CorruptionException en CADA lectura, para siempre: los catch de
// cada stream NO lo capturan porque se lanza aguas arriba del map{}, al abrir el fichero. La
// extensión entra en bucle de crash y el usuario solo puede salir borrando los datos de la app.
val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        Timber.e(e, "DataStore corrupted, resetting settings to defaults")
        emptyPreferences()
    }
)


class KarooCustomFieldExtension : KarooExtension("kcustomfield", BuildConfig.VERSION_NAME) {

    lateinit var karooSystem: KarooSystemService

    // One service-scoped OnNavigationState consumer; views read its latest state (null = no event yet).
    // A state snapshot fed by a live consumer, not a cached data stream, so the "never shareIn" rule does not apply.
    private val navigationState = MutableStateFlow<OnNavigationState.NavigationState?>(null)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val routeTracker by lazy { RouteTracker(karooSystem, navigationState, serviceScope, File(filesDir, "route-progress.json")) }

    companion object {
        lateinit var instance: KarooCustomFieldExtension
            private set
    }


    override val types: List<DataTypeImpl> by lazy {
        listOf(
            CustomDoubleType(karooSystem, "custom-one", 0) ,
            CustomDoubleType(karooSystem, "custom-two", 1) ,
            CustomDoubleType(karooSystem,  "custom-three", 2) ,
            CustomDoubleType(karooSystem,  "vertical-one", 3) ,
            CustomDoubleType(karooSystem,  "vertical-two", 4) ,
            CustomDoubleType(karooSystem,  "vertical-three", 5) ,
            CustomSextupleType(karooSystem,  "sextuple-one", 0) ,
            CustomSextupleType(karooSystem,  "sextuple-two", 1) ,
            CustomSextupleType(karooSystem,  "sextuple-three", 2) ,
            CustomTripleType(karooSystem,  "triple-one", 0) ,
            CustomTripleType(karooSystem,  "triple-two", 1) ,
            CustomTripleType(karooSystem,  "triple-three", 2) ,
            CustomRollingType(karooSystem, "rolling-one", 0),
            CustomRollingType(karooSystem,  "rolling-two", 1),
            CustomRollingType(karooSystem,  "rolling-three", 2),
            CustomClimbType(karooSystem,  "climb-one", 0),
            CustomClimbProfileType(karooSystem, "climbprofile-one", 0, navigationState, routeTracker),
            CustomGraphicType(karooSystem, "power-one", CustomGraphicType.Kind.POWER, navigationState),
            CustomGraphicType(karooSystem, "hr-one", CustomGraphicType.Kind.HR, navigationState),
            CustomGraphicType(karooSystem, "powerhr-one", CustomGraphicType.Kind.POWER_HR, navigationState),
            CustomGraphicType(karooSystem, "speed-one", CustomGraphicType.Kind.SPEED, navigationState),
            CustomGraphicType(karooSystem, "speeddistance-one", CustomGraphicType.Kind.SPEED_DISTANCE, navigationState, routeTracker),
            CustomGraphicType(karooSystem, "gears-one", CustomGraphicType.Kind.GEARS, navigationState),
            BellActionDataType( "custom-bell"),
            // Children are looked up lazily (on view start), so referencing `types` here is safe.
            CustomCarouselType(0, "carousel-one", routeTracker) { id -> types.firstOrNull { it.typeId == id } as? SinkView },
            CustomCarouselType(1, "carousel-two", routeTracker) { id -> types.firstOrNull { it.typeId == id } as? SinkView },
        )
    }


    override fun onCreate() {
        super.onCreate()
        instance = this
        karooSystem = KarooSystemService(applicationContext)
        serviceScope.launch {
            karooSystem.streamNavigationState()
                .retryWhen { cause, attempt ->
                    if (cause is CancellationException) return@retryWhen false
                    Timber.w("CLIMBPROFILE navigation stream ended ($cause), retry $attempt")
                    delay(carouselRetryDelayMs(attempt))
                    true
                }
                .catch { e -> Timber.e(e, "CLIMBPROFILE navigation stream stopped") }
                .collect { navigationState.value = it }
        }
        serviceScope.launch {
            karooSystem.streamActiveRidePage()
                .onCompletion { VisiblePage.fields.value = null } // unknown again: draw everything
                .retrying("ride page", tag = "PAGE")
                .collect { e ->
                    val fields = VisiblePage.fieldsOf(e.page.elements.map { it.dataTypeId })
                    VisiblePage.fields.value = fields
                    Diag.page(fields)
                }
        }
        CouplingRunner(karooSystem, applicationContext).start(serviceScope)
        serviceScope.launch { UpdateChecker.run(applicationContext, karooSystem) }
        serviceScope.launch { LogUploader(karooSystem, applicationContext).run() }

        Timber.d("Service KDouble created")
        karooSystem.connect { connected ->
            if (connected) {
                Timber.d("Connected to Karoo system")
            }
        }
    }

    /** A controller button (AXS...) the rider set to one of our actions. */
    override fun onBonusAction(actionId: String) = CarouselTapReceiver.next(carouselForAction(actionId), "BUTTON")

    override fun onDestroy() {
        serviceScope.cancel() // awaitClose removes the navigation and coupling consumers
        karooSystem.disconnect()
        super.onDestroy()
    }
}