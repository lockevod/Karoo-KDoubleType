package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.FileLogTree
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.DeadObjectException

import androidx.compose.ui.unit.DpSize
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews

import kotlinx.coroutines.CoroutineScope
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow

import kotlinx.coroutines.Job
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter

import com.enderthor.kCustomField.extensions.streamDoubleFieldSettings
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import com.enderthor.kCustomField.BuildConfig
import com.enderthor.kCustomField.R

import com.enderthor.kCustomField.extensions.streamUserProfile
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.HardwareType
import io.hammerhead.karooext.models.ShowCustomStreamState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig

import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.cancel

import kotlinx.coroutines.flow.catch

import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

import timber.log.Timber

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random


@OptIn(ExperimentalGlanceRemoteViewsApi::class)
abstract class CustomDoubleTypeBase(
    private val karooSystem: KarooSystemService,
    datatype: String,
    private val globalIndex: Int
) : DataTypeImpl("kcustomfield", datatype), SinkView {


    private val glance = GlanceRemoteViews()
    private val firstField = { settings: DoubleFieldSettings -> settings.onefield }
    private val secondField = { settings: DoubleFieldSettings -> settings.secondfield }
    private val ishorizontal = { settings: DoubleFieldSettings -> settings.ishorizontal }

    // Decodificado una vez por instancia: startView() se re-entra muy rápido en cambios
    // de página/perfil y re-decodificar el recurso en cada entrada es trabajo inútil.
    @Volatile private var cachedBaseBitmap: Bitmap? = null
    // Scope del último preview servido por esta instancia, para poder cancelarlo cuando llega
    // el siguiente (ver el bloque config.preview en startView).
    @Volatile private var previewScope: CoroutineScope? = null

    private val isKaroo = karooSystem.hardwareType == HardwareType.KAROO

    private val refreshTime: Long
        get() = when (karooSystem.hardwareType) {
            HardwareType.K2 -> RefreshTime.MID.time
            else -> RefreshTime.HALF.time
        }.coerceAtLeast(100L)



    private fun previewFlow(): Flow<StreamState> = flow {
        while (true) {
            emit(StreamState.Streaming(
                DataPoint(
                    dataTypeId,
                    mapOf(DataType.Field.SINGLE to (0..100).random().toDouble()),
                    extension
                )
            ))
            delay(Delay.PREVIEW.time)
        }
    }.flowOn(Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) =
        startInto(context, config, EmitterSink(emitter, config, typeId))

    override fun startInto(context: Context, config: ViewConfig, sink: ViewSink) {
        Timber.d("DOUBLE StartView: field $extension index $globalIndex field $dataTypeId config: $config emitter: $sink")
        Timber.d("VIEWCONFIG [DOUBLE/$dataTypeId]: viewSize=${config.viewSize} gridSize=${config.gridSize} textSize=${config.textSize} effectiveFieldSize=${getEffectiveFieldSize(config.gridSize.second, config.textSize)}")

        val scopeJob = Job()
        val scope = CoroutineScope(fieldDispatcher + scopeJob)
        // setCancellable ignora deliberadamente el cancel cuando config.preview=true (cancelarlo
        // ahí dejaba el editor de perfiles en blanco), así que el scope de un preview no lo
        // cancela NADIE en el acto: el apagado va con margen, en el propio setCancellable
        // (ver Delay.PREVIEW_GRACE abajo). Aquí solo se sustituye un preview por el siguiente.
        // OJO: NO cancelar desde una invocación viva. karoo-ext resuelve la implementación por
        // typeId pero guarda las vistas por id de attachment, así que el editor de perfiles y
        // una vista de ruta del MISMO datatype pueden estar attachados a la vez; cancelar el
        // preview desde la vista viva congelaría el editor que el usuario está mirando.
        if (config.preview) {
            previewScope?.cancel()
            previewScope = scope
        }
        // Local a ESTA invocación de startView. `types` en KarooCustomFieldExtension es un
        // `by lazy`, así que existe UN solo objeto por datatype durante toda la vida del
        // proceso: con un campo de instancia, el cancel de una vista anterior — que el SDK
        // puede disparar DESPUÉS de haber arrancado la siguiente — ponía el flag a true y
        // congelaba la vista nueva el resto de la ruta, con todos sus streams vivos.
        val isCancelled = AtomicBoolean(false)
        val diagKey = Diag.viewKey("DOUBLE", globalIndex, config.preview)
        val pacer = sink.newPacer()
        Diag.fieldStart(diagKey, "grid=${config.gridSize} text=${config.textSize}")
        ViewState.setCancelled(false)
        val effectiveFieldSize = getEffectiveFieldSize(config.gridSize.second, config.textSize)

        val dataflow = context.streamDoubleFieldSettings()
            .onStart {
                Timber.d("Iniciando streamDoubleFieldSettings")
                emit(previewDoubleFieldSettings as MutableList<DoubleFieldSettings>)
            }
            .combine(
                context.streamGeneralSettings()
                    .onStart {
                        Timber.d("Iniciando streamGeneralSettings")
                        emit(GeneralSettings())
                    }
            ) { settings, generalSettings ->
                settings to generalSettings
            }.combine(
                karooSystem.streamUserProfile()

            ) { (settings, generalSettings), userProfile ->
                GlobalConfigState(settings, generalSettings, userProfile)
            }.distinctUntilChanged()



        val configjob = scope.launch(Dispatchers.IO) {
            sink.onNext(UpdateGraphicConfig(showHeader = false))
            sink.onNext(ShowCustomStreamState(message = "", color = null))
            awaitCancellation()
        }

        val baseBitmap = cachedBaseBitmap
            ?: BitmapFactory.decodeResource(context.resources, R.drawable.circle).also { cachedBaseBitmap = it }
        val viewjob = scope.launch {
            try {
                Timber.d("DOUBLE Starting view: $extension $globalIndex ")

                try {
                    if (!config.preview && sink.standalone) {
                            try {
                                val initialRemoteViews = withContext(Dispatchers.Main) {
                                    glance.compose(context, DpSize.Unspecified) {
                                        NotSupported("Searching ...",21)
                                    }.remoteViews
                                }
                                withContext(Dispatchers.Main) {
                                    sink.updateView(initialRemoteViews); pacer.mark()
                                }

                            } catch (e: Exception) {
                                Timber.e(e, "DOUBLE Error en vista inicial: $extension $globalIndex ")
                            }
                        // Jitter 400-700ms para desincronizar arranques entre fields sin
                        // exponer al usuario a esperas largas viendo "Searching…" (antes 400-1900ms).
                        delay(400L + (Random.nextInt(4) * 100L))

                    }

                    Timber.d("DOUBLE Starting view flow: $extension $globalIndex  karooSystem@$karooSystem ")


                    dataflow.flatMapLatest { state ->
                            val (settings, generalSettings, userProfile) = state

                            if (userProfile == null) {
                                Timber.d("DOUBLE UserProfile no disponible")
                                return@flatMapLatest flowOf(Triple(
                                    StreamState.Searching,
                                    StreamState.Searching,
                                    state
                                ))
                            }

                            val currentSettings = settings.getOrNull(globalIndex)
                                ?: throw IndexOutOfBoundsException("Invalid index $globalIndex")

                            val primaryField = firstField(currentSettings)
                            val secondaryField = secondField(currentSettings)
                            Diag.fieldConfig(diagKey, listOf(primaryField.kaction, secondaryField.kaction), "hide=${currentSettings.hideEmpty}")

                            val headwindFlow =
                                if (listOf(primaryField, secondaryField).any { it.kaction.name == "HEADWIND" } && generalSettings.isheadwindenabled)
                                    createHeadwindFlow(karooSystem, refreshTime) else flowOf(StreamHeadWindData(0.0, 0.0))

                            val firstFieldFlow = if (!config.preview) karooSystem.getFieldFlow(primaryField, headwindFlow, generalSettings, context = context, isCancelledProvider = { isCancelled.get() }) else previewFlow()
                            val secondFieldFlow = if (!config.preview) karooSystem.getFieldFlow(secondaryField, headwindFlow, generalSettings, context = context, isCancelledProvider = { isCancelled.get() }) else previewFlow()

                            combine(firstFieldFlow, secondFieldFlow) { firstState, secondState ->
                                Triple(firstState, secondState, state)
                            }
                    }
                    // La vista es función pura de (estado1, estado2, config) más constantes de
                    // esta invocación. StreamState.Streaming y DataPoint son data class, así que
                    // la igualdad es estructural: si la terna repite, la composición Glance y el
                    // updateView por Binder que vendrían detrás son trabajo tirado.
                    .distinctUntilChanged()
                    .whileShown(sink.shown)
                    .onEach { Diag.input(diagKey) }
                    .conflate()
                    .onEach { Diag.renderStart(diagKey) }.onEach { (firstFieldState, secondFieldState, globalConfig) ->

                        if (isCancelled.get()) {
                            Timber.d("DOUBLE Skipping update, job cancelled: $extension $globalIndex")
                            return@onEach
                        }

                            val (setting, generalSettings, userProfile) = globalConfig

                            if (userProfile == null) {
                                Timber.d("UserProfile no disponible")
                                return@onEach
                            }
                            val settings = setting[globalIndex]

                            val (firstvalue, firstIconcolor, firstColorzone, isleftzone, firstvalueRight) = getFieldState(
                                firstFieldState,
                                firstField(settings),
                                context,
                                userProfile,
                                generalSettings.ispalettezwift
                            )

                            val (secondvalue, secondIconcolor, secondColorzone, isrightzone, secondvalueRight) = getFieldState(
                                secondFieldState,
                                secondField((settings)),
                                context,
                                userProfile,
                                generalSettings.ispalettezwift
                            )

                            val (winddiff, windtext) = if (firstFieldState !is StreamState || secondFieldState !is StreamState) {
                                val windData = (firstFieldState as? StreamHeadWindData)
                                    ?: (secondFieldState as StreamHeadWindData)
                                windData.diff to convertWindSpeed(windData.windSpeed, userProfile.preferredUnit.distance).roundToInt().toString()
                            } else 0.0 to ""

                            val fieldNumber = when {
                                firstFieldState is StreamState && secondFieldState is StreamState -> 3
                                firstFieldState is StreamState -> 0
                                secondFieldState is StreamState -> 1
                                else -> 2
                            }

                            val clayout = when {
                                generalSettings.iscenterkaroo -> when (config.alignment) {
                                    ViewConfig.Alignment.CENTER -> FieldPosition.CENTER
                                    ViewConfig.Alignment.LEFT -> FieldPosition.LEFT
                                    ViewConfig.Alignment.RIGHT -> FieldPosition.RIGHT
                                }
                                ishorizontal(settings) -> generalSettings.iscenteralign
                                else -> generalSettings.iscentervertical
                            }

                            // Ocultar mitad sin datos: solo con el switch y nunca en preview (los
                            // DataPoints de preview solo llevan SINGLE). RollingFieldScreen solo
                            // soporta SMALL/MEDIUM, así que en tamaños mayores no se oculta nada.
                            val minVisible = if (effectiveFieldSize == FieldSize.SMALL || effectiveFieldSize == FieldSize.MEDIUM) 1 else 2
                            val empty = listOf(
                                isEmptyMetric(firstFieldState as? StreamState, firstField(settings).kaction),
                                isEmptyMetric(secondFieldState as? StreamState, secondField(settings).kaction)
                            )
                            val visible = visibleIndices(settings.hideEmpty && !config.preview, empty, minVisible)
                            if (settings.hideEmpty && FileLogTree.enabled) Diag.hide(diagKey, visible, empty, listOf(firstFieldState, secondFieldState))

                            try {
                                if (isCancelled.get()) {
                                    Timber.d("DOUBLE Skipping composition, job cancelled: $extension $globalIndex")
                                    return@onEach
                                }
                                withContext(Dispatchers.Main) {
                                    if (isCancelled.get()) return@withContext
                                    val newView = glance.compose(context, DpSize.Unspecified) {
                                        if (visible.size == 1) {
                                            val first = visible[0] == 0
                                            val rawState = if (first) firstFieldState else secondFieldState
                                            val kaction = (if (first) firstField(settings) else secondField(settings)).kaction
                                            RollingFieldScreen(
                                                if (first) firstvalue else secondvalue,
                                                isIntField(kaction, false, false, generalSettings.distanceWithDecimals),
                                                kaction,
                                                if (first) firstIconcolor else secondIconcolor,
                                                if (first) firstColorzone else secondColorzone,
                                                effectiveFieldSize,
                                                isKaroo,
                                                clayout,
                                                windtext,
                                                winddiff.roundToInt(),
                                                baseBitmap,
                                                rawState is StreamState,
                                                config.textSize,
                                                if (first) isleftzone else isrightzone,
                                                config.preview,
                                                if (first) firstvalueRight else secondvalueRight,
                                                fieldState = rawState as? StreamState
                                            )
                                        } else DoubleScreenSelector(
                                            fieldNumber,
                                            ishorizontal(settings),
                                            firstvalue,
                                            secondvalue,
                                            firstField(settings),
                                            secondField(settings),
                                            firstIconcolor,
                                            secondIconcolor,
                                            firstColorzone,
                                            secondColorzone,
                                            effectiveFieldSize,
                                            isKaroo,
                                            clayout,
                                            windtext,
                                            winddiff.roundToInt(),
                                            baseBitmap,
                                            generalSettings.isdivider,
                                            firstvalueRight,
                                            secondvalueRight,
                                            false,
                                            if (firstFieldState is StreamState) firstFieldState else null,
                                            if (secondFieldState is StreamState) secondFieldState else null,
                                            generalSettings.distanceWithDecimals,
                                            config.viewSize.first
                                        )
                                    }.remoteViews
                                    pacer.awaitSlot()
                                    if (!isCancelled.get()) { sink.updateChanged(newView); pacer.mark(); Diag.rendered(diagKey); pacer.awaitSlot() }
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) {
                                    Timber.d("DOUBLE View update cancelled normally: $extension $globalIndex")
                                } else {
                                    Timber.e(e, "DOUBLE Error composing/updating view: $extension $globalIndex")
                                    if (coroutineContext.isActive && !isCancelled.get()) {
                                        throw e
                                    }
                                }
                            }

                        }
                        .catch { e ->
                            when (e) {
                                is CancellationException -> {
                                    Timber.d("DOUBLE Flow cancelled: $extension $globalIndex")
                                    throw e
                                }
                                else -> {
                                    Timber.e(e, "DOUBLE Flow error: $extension $globalIndex")
                                    throw e
                                }
                            }
                        }
                        .retryWhen { cause, attempt ->

                            when {

                                cause is CancellationException && isCancelled.get() -> {
                                    Timber.d("DOUBLE No se reintenta el flujo cancelado por el emitter: $extension $globalIndex")
                                    false
                                }
                                attempt > 4 -> {
                                    Timber.e(cause, "DOUBLE Max retries reached: $extension $globalIndex (attempt $attempt)")
                                    delay(Delay.RETRY_LONG.time)
                                    true
                                }
                                else -> {
                                    Timber.w(cause, "DOUBLE Retrying flow: $extension $globalIndex (attempt $attempt)")
                                    delay(Delay.RETRY_SHORT.time)
                                    true
                                }
                            }

                        }
                        .launchIn(scope)

                } catch (e: CancellationException) {
                    Timber.d("DOUBLE View operation cancelled: $extension $globalIndex ")
                    throw e
                }
                catch (e: DeadObjectException) {
                    Timber.e(e, "DOUBLE Dead object en vista principal, parando")
                    scope.cancel()
                }

          } catch (e: Exception) {
                Timber.e(e, "DOUBLE ViewJob error: $extension $globalIndex ")
                if (!scope.isActive) return@launch
                delay(1000L)

            }
        }

        sink.setCancellable {
            try {
                Timber.d("CANCEL DOUBLE config.preview=%s", config.preview)
                if (config.preview) {
                    Timber.w("Emitter.setCancellable ignored because config.preview=true (profile/preview). extension=$extension index=$globalIndex")
                    // Cancelar el scope aquí mismo dejaba el editor de perfiles en blanco, así que no se
                    // cancela en el acto — pero tampoco puede no cancelarse nunca: así quedaba un previewFlow
                    // por datatype emitiendo cada 2s y componiendo Glance contra un emitter muerto durante el
                    // resto de la sesión. Se apaga con margen: si el editor sigue vivo volverá a llamar a
                    // startView y ese preview nuevo sustituye a este antes de que expire la gracia.
                    scope.launch {
                        delay(Delay.PREVIEW_GRACE.time)
                        Timber.d("Preview scope self-cancel tras gracia: $extension $globalIndex")
                        scope.cancel()
                    }
                    return@setCancellable
                }



                Timber.d("Iniciando cancelación de CustomDoubleTypeBase")

                isCancelled.set(true)
                Diag.fieldStop(diagKey)
                ViewState.setCancelled(true)

                configjob.cancel()
                viewjob.cancel()
                scope.cancel()
                scopeJob.cancel()

                Timber.d("Cancelación de CustomDoubleTypeBase completada")

            } catch (e: CancellationException) {

            } catch (e: Exception) {
                Timber.e(e, "Error durante la cancelación")
            }

        }
    }
}