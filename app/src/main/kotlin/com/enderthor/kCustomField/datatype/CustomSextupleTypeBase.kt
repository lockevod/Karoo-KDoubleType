package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.Diag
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

import com.enderthor.kCustomField.extensions.streamSextupleFieldSettings
import com.enderthor.kCustomField.extensions.streamGeneralSettings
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
abstract class CustomSextupleTypeBase(
    private val karooSystem: KarooSystemService,
    datatype: String,
    private val globalIndex: Int
) : DataTypeImpl("kcustomfield", datatype), SinkView {


    private val glance = GlanceRemoteViews()
    private val firstField = { settings: SextupleFieldSettings -> settings.onefield }
    private val secondField = { settings: SextupleFieldSettings -> settings.secondfield }
    private val thirdField = { settings: SextupleFieldSettings -> settings.thirdfield }
    private val fourthField = { settings: SextupleFieldSettings -> settings.fourthfield }
    private val fifthField = { settings: SextupleFieldSettings -> settings.fifthfield }
    private val sixthField = { settings: SextupleFieldSettings -> settings.sixthfield }

    private val isKaroo = karooSystem.hardwareType == HardwareType.KAROO

    private val refreshTime: Long
        get() = when (karooSystem.hardwareType) {
            HardwareType.K2 -> RefreshTime.MID.time
            else -> RefreshTime.HALF.time
        }.coerceAtLeast(100L)

    // Decodificado una vez por instancia: startView() se re-entra muy rápido en cambios
    // de página/perfil y re-decodificar el recurso en cada entrada es trabajo inútil.
    @Volatile private var cachedBaseBitmap: Bitmap? = null
    // Scope del último preview servido por esta instancia, para poder cancelarlo cuando llega
    // el siguiente (ver el bloque config.preview en startView).
    @Volatile private var previewScope: CoroutineScope? = null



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
        Timber.d("SEXTUPLE StartView: field $extension index $globalIndex field $dataTypeId config: $config emitter: $sink")
        val effectiveFieldSize = getEffectiveFieldSize(config.gridSize.second, config.textSize)
        Timber.d("VIEWCONFIG [SEXTUPLE/$dataTypeId]: viewSize=${config.viewSize} gridSize=${config.gridSize} textSize=${config.textSize} effectiveFieldSize=$effectiveFieldSize")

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
        val diagKey = Diag.viewKey("SEXTUPLE", globalIndex, config.preview)
        val pacer = sink.newPacer()
        Diag.fieldStart(diagKey, "grid=${config.gridSize} text=${config.textSize}")
        ViewState.setCancelled(false)

        val dataflow = context.streamSextupleFieldSettings()
            .onStart {
                Timber.d("Iniciando streamSextupleFieldSettings")
                emit(previewSextupleFieldSettings as MutableList<SextupleFieldSettings>)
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
                SextupleGlobalConfigState(settings, generalSettings, userProfile)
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
                Timber.d("SEXTUPLE Starting view: $extension $globalIndex ")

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
                            Timber.e(e, "SEXTUPLE Error en vista inicial: $extension $globalIndex ")
                        }
                        // Jitter 400-700ms para desincronizar arranques entre fields sin
                        // exponer al usuario a esperas largas viendo "Searching…" (antes 400-1900ms).
                        delay(400L + (Random.nextInt(4) * 100L))

                    }

                    Timber.d("SEXTUPLE Starting view flow: $extension $globalIndex  karooSystem@$karooSystem ")

                    dataflow
                        .flatMapLatest { state ->
                            val (settings, generalSettings, userProfile) = state

                            if (userProfile == null) {
                                Timber.d("SEXTUPLE UserProfile no disponible")
                                return@flatMapLatest flowOf(
                                    Triple(
                                        StreamState.Searching,
                                        StreamState.Searching,
                                        state
                                    )
                                )
                            }

                            val currentSettings = settings.getOrNull(globalIndex)
                                ?: throw IndexOutOfBoundsException("Invalid index $globalIndex")

                            val primaryField = firstField(currentSettings)
                            val secondaryField = secondField(currentSettings)
                            val thirdField = thirdField(currentSettings)
                            val fourthField = fourthField(currentSettings)
                            val fifthField = fifthField(currentSettings)
                            val sixthField = sixthField(currentSettings)
                            Diag.fieldConfig(diagKey, listOf(primaryField, secondaryField, thirdField, fourthField, fifthField, sixthField).map { it.kaction })

                            val headwindFlow =
                                if (listOf(
                                        primaryField, secondaryField,
                                        thirdField, fourthField,
                                        fifthField, sixthField
                                    ).any { it.kaction.name == "HEADWIND" } && generalSettings.isheadwindenabled
                                )
                                    createHeadwindFlow(karooSystem, refreshTime) else flowOf(
                                    StreamHeadWindData(0.0, 0.0)
                                )

                            val firstFieldFlow = if (!config.preview) karooSystem.getFieldFlow(
                                primaryField,
                                headwindFlow,
                                generalSettings,
                                context = context, isCancelledProvider = { isCancelled.get() }
                            ) else previewFlow()
                            val secondFieldFlow = if (!config.preview) karooSystem.getFieldFlow(
                                secondaryField,
                                headwindFlow,
                                generalSettings,
                                context = context, isCancelledProvider = { isCancelled.get() }
                            ) else previewFlow()
                            val thirdFieldFlow = if (!config.preview) karooSystem.getFieldFlow(
                                thirdField,
                                headwindFlow,
                                generalSettings,
                                context = context, isCancelledProvider = { isCancelled.get() }
                            ) else previewFlow()
                            val fourthFieldFlow = if (!config.preview) karooSystem.getFieldFlow(
                                fourthField,
                                headwindFlow,
                                generalSettings,
                                context = context, isCancelledProvider = { isCancelled.get() }
                            ) else previewFlow()
                            val fifthFieldFlow = if (!config.preview) karooSystem.getFieldFlow(
                                fifthField,
                                headwindFlow,
                                generalSettings,
                                context = context, isCancelledProvider = { isCancelled.get() }
                            ) else previewFlow()
                            val sixthFieldFlow = if (!config.preview) karooSystem.getFieldFlow(
                                sixthField,
                                headwindFlow,
                                generalSettings,
                                context = context, isCancelledProvider = { isCancelled.get() }
                            ) else previewFlow()
                            val combinedFlow1 = combine(
                                firstFieldFlow,
                                secondFieldFlow,
                                thirdFieldFlow
                            ) { first: Any, second: Any, third: Any ->
                                Triple(first, second, third)
                            }
                            val combinedFlow2 = combine(
                                fourthFieldFlow,
                                fifthFieldFlow,
                                sixthFieldFlow
                            ) { fourth: Any, fifth: Any, sixth: Any ->
                                Triple(
                                    fourth,
                                    fifth,
                                    sixth
                                )
                            }

                            combine(
                                combinedFlow1,
                                combinedFlow2
                            ) { triple1, triple2 ->
                                val (firstState, secondState, thirdState) = triple1
                                val (fourthState, fifthState, sixthState) = triple2

                                SextupleResultData(
                                    firstState,
                                    secondState,
                                    thirdState,
                                    fourthState,
                                    fifthState,
                                    sixthState,
                                    state
                                )
                            }
                        }
                        // La vista es función pura de los 6 estados más la config: si la tupla
                        // repite, la composición Glance y el updateView por Binder que vendrían
                        // detrás son trabajo tirado. StreamState/DataPoint son data class.
                        .distinctUntilChanged()
                        .whileShown(sink.shown)
                        .onEach { Diag.input(diagKey) }
                        .conflate()
                        .onEach { Diag.renderStart(diagKey) }
                        .onEach { result ->

                        if (isCancelled.get()) {
                            Timber.d("SEXTUPLE Skipping update, job cancelled: $extension $globalIndex")
                            return@onEach
                        }
                        val (firstFieldState, secondFieldState, thirdFieldState,
                        fourthFieldState, fifthFieldState, sixthFieldState, globalConfig) = result as SextupleResultData

                        val setting = globalConfig.settings
                        val generalSettings = globalConfig.generalSettings
                        val userProfile = globalConfig.userProfile

                        if (userProfile == null) {
                                Timber.d("UserProfile no disponible")
                                return@onEach
                            }
                            val settings = setting[globalIndex]

                            val (firstvalue, firstIconcolor, firstColorzone, _, firstvalueRight) = getFieldState(
                                firstFieldState,
                                firstField(settings),
                                context,
                                userProfile,
                                generalSettings.ispalettezwift
                            )

                            val (secondvalue, secondIconcolor, secondColorzone, _, secondvalueRight) = getFieldState(
                                secondFieldState,
                                secondField(settings),
                                context,
                                userProfile,
                                generalSettings.ispalettezwift
                            )

                            val (thirdvalue, thirdIconcolor, thirdColorzone, _, thirdvalueRight) = getFieldState(
                                thirdFieldState,
                                thirdField(settings),
                                context,
                                userProfile,
                                generalSettings.ispalettezwift
                            )

                            val (fourthvalue, fourthIconcolor, fourthColorzone, _, fourthvalueRight) = getFieldState(
                                fourthFieldState,
                                fourthField(settings),
                                context,
                                userProfile,
                                generalSettings.ispalettezwift
                            )

                            val (fifthvalue, fifthIconcolor, fifthColorzone, _, fifthvalueRight) = getFieldState(
                                fifthFieldState,
                                fifthField(settings),
                                context,
                                userProfile,
                                generalSettings.ispalettezwift
                            )

                            val (sixthvalue, sixthIconcolor, sixthColorzone, _, sixthvalueRight) = getFieldState(
                                sixthFieldState,
                                sixthField(settings),
                                context,
                                userProfile,
                                generalSettings.ispalettezwift
                            )
                            val (winddiff, windtext) = listOf(
                                firstFieldState, secondFieldState,
                                thirdFieldState, fourthFieldState,
                                fifthFieldState, sixthFieldState
                            ).firstOrNull { it is StreamHeadWindData }
                                ?.let { it as StreamHeadWindData }
                                ?.let { it.diff to convertWindSpeed(it.windSpeed, userProfile.preferredUnit.distance).roundToInt().toString() }
                                ?: (0.0 to "")

                            val fieldNumber = 2

                            val clayout = when {
                                generalSettings.iscenterkaroo -> when (config.alignment) {
                                    ViewConfig.Alignment.CENTER -> FieldPosition.CENTER
                                    ViewConfig.Alignment.LEFT -> FieldPosition.LEFT
                                    ViewConfig.Alignment.RIGHT -> FieldPosition.RIGHT
                                }
                                else -> generalSettings.iscentervertical
                            }

                            try {
                                if (isCancelled.get()) {
                                    Timber.d("SEXTUPLE Skipping composition, job cancelled: $extension $globalIndex")
                                    return@onEach
                                }
                                withContext(Dispatchers.Main) {
                                    if (isCancelled.get()) return@withContext
                                    val newView = glance.compose(context, DpSize.Unspecified) {
                                        SextupleScreenSelector(
                                            fieldNumber,
                                            false,
                                            firstvalue,
                                            secondvalue,
                                            thirdvalue,
                                            fourthvalue,
                                            fifthvalue,
                                            sixthvalue,
                                            firstField(settings),
                                            secondField(settings),
                                            thirdField(settings),
                                            fourthField(settings),
                                            fifthField(settings),
                                            sixthField(settings),
                                            firstIconcolor,
                                            secondIconcolor,
                                            thirdIconcolor,
                                            fourthIconcolor,
                                            fifthIconcolor,
                                            sixthIconcolor,
                                            firstColorzone,
                                            secondColorzone,
                                            thirdColorzone,
                                            fourthColorzone,
                                            fifthColorzone,
                                            sixthColorzone,
                                            effectiveFieldSize,
                                            isKaroo,
                                            clayout,
                                            windtext,
                                            winddiff.roundToInt(),
                                            baseBitmap,
                                            generalSettings.isdivider,
                                            firstvalueRight,
                                            secondvalueRight,
                                            thirdvalueRight,
                                            fourthvalueRight,
                                            fifthvalueRight,
                                            sixthvalueRight,
                                            firstFieldState = firstFieldState as? StreamState,
                                            secondFieldState = secondFieldState as? StreamState,
                                            thirdFieldState = thirdFieldState as? StreamState,
                                            fourthFieldState = fourthFieldState as? StreamState,
                                            fifthFieldState = fifthFieldState as? StreamState,
                                            sixthFieldState = sixthFieldState as? StreamState,
                                            distanceWithDecimals = generalSettings.distanceWithDecimals
                                        )
                                    }.remoteViews
                                    pacer.awaitSlot()
                                    if (!isCancelled.get()) { sink.updateChanged(newView); pacer.mark(); Diag.rendered(diagKey); pacer.awaitSlot() }
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) {
                                    Timber.d("SEXTUPLE View update cancelled normally: $extension $globalIndex")
                                } else {
                                    Timber.e(e, "SEXTUPLE Error composing/updating view: $extension $globalIndex")
                                    if (coroutineContext.isActive && !isCancelled.get()) {
                                        throw e
                                    }
                                }
                            }

                        }
                        .catch { e ->
                            when (e) {
                                is CancellationException -> {
                                    Timber.d("SEXTUPLE Flow cancelled: $extension $globalIndex")
                                    throw e
                                }
                                else -> {
                                    Timber.e(e, "SEXTUPLE Flow error: $extension $globalIndex")
                                    throw e
                                }
                            }
                        }
                        .retryWhen { cause, attempt ->

                            when {

                                cause is CancellationException && isCancelled.get() -> {
                                    Timber.d("SEXTUPLE No se reintenta el flujo cancelado por el emitter: $extension $globalIndex")
                                    false
                                }
                                attempt > 4 -> {
                                    Timber.e(cause, "SEXTUPLE Max retries reached: $extension $globalIndex (attempt $attempt)")
                                    delay(Delay.RETRY_LONG.time)
                                    true
                                }
                                else -> {
                                    Timber.w(cause, "SEXTUPLE Retrying flow: $extension $globalIndex (attempt $attempt)")
                                    delay(Delay.RETRY_SHORT.time)
                                    true
                                }
                            }

                        }
                        .launchIn(scope)

                } catch (e: CancellationException) {
                    Timber.d("SEXTUPLE View operation cancelled: $extension $globalIndex ")
                    throw e
                }
                catch (e: DeadObjectException) {
                    Timber.e(e, "SEXTUPLE Dead object en vista principal, parando")
                    scope.cancel()
                }

          } catch (e: Exception) {
                Timber.e(e, "SEXTUPLE ViewJob error: $extension $globalIndex ")
                if (!scope.isActive) return@launch
                delay(1000L)

            }
        }

        sink.setCancellable {
            try {
                if (config.preview) {
                    // Cancelar el scope aquí mismo dejaba el editor de perfiles en blanco, así
                    // que no se cancela en el acto — pero tampoco puede no cancelarse nunca: así
                    // quedaba un previewFlow por datatype emitiendo cada 2s y componiendo Glance
                    // contra un emitter muerto durante el resto de la sesión. Se apaga con
                    // margen: si el editor sigue vivo volverá a llamar a startView y ese preview
                    // nuevo sustituye a este antes de que expire la gracia.
                    scope.launch {
                        delay(Delay.PREVIEW_GRACE.time)
                        Timber.d("Preview scope self-cancel tras gracia: $extension $globalIndex")
                        scope.cancel()
                    }
                    return@setCancellable
                }

                Timber.d("SEXTUPLE Emitter.setCancellable: extension=$extension index=$globalIndex")

                isCancelled.set(true)
                Diag.fieldStop(diagKey)
                ViewState.setCancelled(true)
                configjob.cancel()
                viewjob.cancel()
                scope.cancel()
                scopeJob.cancel()

            } catch (_: CancellationException) {
                // normal
            } catch (e: Exception) {
                Timber.e(e, "SEXTUPLE Error durante la cancelación: $extension $globalIndex")
            }

        }
    }
}