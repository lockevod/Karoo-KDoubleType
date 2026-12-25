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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Job
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import com.enderthor.kCustomField.extensions.consumerFlow
import com.enderthor.kCustomField.extensions.streamOneFieldSettings
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import com.enderthor.kCustomField.R
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.HardwareType
import io.hammerhead.karooext.models.ShowCustomStreamState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.UserProfile
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random


@OptIn(ExperimentalGlanceRemoteViewsApi::class)
abstract class CustomRollingTypeBase(
    private val karooSystem: KarooSystemService,
    datatype: String,
    private val index: Int
) : DataTypeImpl("kcustomfield", datatype), SinkView {


    private val glance = GlanceRemoteViews()
    private val firstField = { settings: OneFieldSettings -> settings.onefield }
    private val secondField = { settings: OneFieldSettings -> settings.secondfield }
    private val thirdField = { settings: OneFieldSettings -> settings.thirdfield }
    private val rollingtime = { settings: OneFieldSettings -> settings.rollingtime }
    private val isextratime = { settings: OneFieldSettings -> settings.isextratime }

    // Decodificado una vez por instancia: startView() se re-entra muy rápido en cambios
    // de página/perfil y re-decodificar el recurso en cada entrada es trabajo inútil.
    @Volatile private var cachedBaseBitmap: Bitmap? = null
    // Scope del último preview servido por esta instancia, para poder cancelarlo cuando llega
    // el siguiente (ver el bloque config.preview en startView).
    @Volatile private var previewScope: CoroutineScope? = null

    private val isKaroo = karooSystem.hardwareType == HardwareType.KAROO

    private val refreshTime: Long
        get() = if (karooSystem.hardwareType == HardwareType.K2)
            RefreshTime.MID.time + RefreshTime.EXTRA_ROLLING.time else RefreshTime.HALF.time + RefreshTime.EXTRA_ROLLING.time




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
    }

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) =
        startInto(context, config, EmitterSink(emitter, config, typeId))

    override fun startInto(context: Context, config: ViewConfig, sink: ViewSink) {
        Timber.d("ROLLING StartView: field $extension index $index field $dataTypeId config: $config")
        Timber.d("VIEWCONFIG [ROLLING/$dataTypeId]: viewSize=${config.viewSize} gridSize=${config.gridSize} textSize=${config.textSize} effectiveFieldSize=${getEffectiveFieldSize(config.gridSize.second, config.textSize)}")


        val scopeJob = Job()
        val scope = CoroutineScope(Dispatchers.IO + scopeJob)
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
        val diagKey = Diag.viewKey("ROLLING", index, config.preview)
        val pacer = sink.newPacer()
        Diag.fieldStart(diagKey, "grid=${config.gridSize} text=${config.textSize}")
        ViewState.setCancelled(false)



        val globalIndex = index

        val configjob = scope.launch {
            sink.onNext(UpdateGraphicConfig(showHeader = false))
            sink.onNext(ShowCustomStreamState(message = "", color = null))
            awaitCancellation()
        }

        val baseBitmap = cachedBaseBitmap
            ?: BitmapFactory.decodeResource(context.resources, R.drawable.circle).also { cachedBaseBitmap = it }

        val viewjob = scope.launch {
            try {
                // Perfil reactivo: antes se leía UNA vez con first() y un cambio de perfil
                // (unidades, zonas, FTP) a mitad de ruta no se reflejaba hasta recrear la
                // vista. Se mantiene la espera inicial (el arranque no cambia) y un colector
                // en el mismo scope actualiza el valor; se lee .value en cada render.
                val userProfileFlow = MutableStateFlow(karooSystem.consumerFlow<UserProfile>().first())
                if (!config.preview) {
                    // catch obligatorio: el scope no tiene SupervisorJob, y una excepción
                    // binder aquí (DeadObjectException) cancelaría TODO el scope de la vista.
                    // En preview no se lanza: setCancellable se ignora y el consumer IPC
                    // quedaría registrado para siempre en cada re-entrada del editor.
                    karooSystem.consumerFlow<UserProfile>()
                        .catch { e -> Timber.e(e, "ROLLING profile collector error: $extension $globalIndex") }
                        .onEach { userProfileFlow.value = it }
                        .launchIn(scope)
                }

                // Optimización: usar stateIn con timeout más largo para evitar recrear flows
                // Usar previewOneFieldSettings (3 items) como valor inicial para evitar
                // IndexOutOfBoundsException en globalIndex 1 y 2 antes de que carguen los settings reales.
                val settings = context.streamOneFieldSettings()
                    .stateIn(
                        scope,
                        SharingStarted.WhileSubscribed(5000L), // Aumentado timeout
                        previewOneFieldSettings
                    )

                val generalSettings = context.streamGeneralSettings()
                    .stateIn(
                        scope,
                        SharingStarted.WhileSubscribed(5000L), // Aumentado timeout
                        GeneralSettings()
                    )
                delay(50L + (Random.nextInt(4) * 15L))

                try {
                    if (!config.preview && sink.standalone) {
                        withContext(Dispatchers.Main) {
                            val startedRemoteViews = glance.compose(context, DpSize.Unspecified) {
                                NotSupported("Searching...", 22)
                            }.remoteViews
                            sink.updateView(startedRemoteViews); pacer.mark()
                        }

                        delay(600L + (Random.nextInt(5) * 100L))
                    }
                } catch (e: Exception) {
                    Timber.e(
                        e,
                        "ROLLING Error en vista inicial: $extension $globalIndex "
                    )
                }


                val cyclicIndexFlow = settings.flatMapLatest { settings ->
                    if (settings.isNotEmpty() && globalIndex in settings.indices && rollingtime(settings[globalIndex]).time > 0L) {
                        flow {
                            var cyclicindex = 0
                            val currentSetting = settings[globalIndex]
                            while (true) {
                                emit(cyclicindex)
                                val delayFactor = if (isextratime(currentSetting) && cyclicindex == 0) 3 else 1

                                cyclicindex = when (cyclicindex) {
                                    0 -> if (secondField(currentSetting).isactive) 1 else if (thirdField(currentSetting).isactive) 2 else 0
                                    1 -> if (thirdField(currentSetting).isactive) 2 else 0
                                    else -> 0
                                }

                                delay(delayFactor * rollingtime(currentSetting).time)
                            }
                        }
                        .flowOn(Dispatchers.IO)
                        .distinctUntilChanged()
                        .catch { e ->
                            Timber.e(e, "Error in cyclicIndexFlow")
                            emit(0)
                        }
                    } else {
                        flowOf(0)
                    }
                }.stateIn(scope, SharingStarted.WhileSubscribed(2000L), 0) // Añadido timeout

                val combinedFlow = combine(
                    settings,
                    generalSettings,
                    cyclicIndexFlow
                ) { settings, generalSettings, cyclicIndex ->
                    Triple(settings, generalSettings, cyclicIndex)
                }.distinctUntilChanged()

                combinedFlow
                    .flatMapLatest { (settings, generalSetting, cyclicIndex) ->
                        val currentSetting = settings.getOrNull(globalIndex)
                            ?: return@flatMapLatest flowOf(
                                Triple(
                                    previewOneFieldSettings,
                                    GeneralSettings(),
                                    0
                                ) to Triple(settings, generalSetting, cyclicIndex)
                            )

                        val primaryField = firstField(currentSetting)
                        val secondaryField = secondField(currentSetting)
                        val thirdField = thirdField(currentSetting)
                        Diag.fieldConfig(diagKey, listOf(primaryField, secondaryField, thirdField).map { it.kaction })

                        val headwindFlow =
                            if (listOf(
                                    primaryField,
                                    secondaryField,
                                    thirdField
                                ).any { it.kaction.name == "HEADWIND" } && generalSetting.isheadwindenabled && !config.preview
                            )
                                createHeadwindFlow(karooSystem, refreshTime) else flowOf(
                                StreamHeadWindData(0.0, 0.0)
                            )

                        val firstFieldFlow = if (!config.preview)  karooSystem.getFieldFlow(
                            primaryField,
                            headwindFlow,
                            generalSetting,
                            context = context, isCancelledProvider = { isCancelled.get() }
                        ) else previewFlow()
                        // Un campo que no puede llegar a mostrarse no se suscribe: solo abría un
                        // consumer Binder invisible cuyas emisiones, al no haber dedup aquí,
                        // recomponían el campo visible sin que cambiara nada. Por defecto el 2º y
                        // el 3º vienen isactive=false (Configdata.kt), así que esto le pasaba a
                        // todo el mundo de fábrica.
                        // Las DOS condiciones de cyclicIndexFlow, no solo isactive: con
                        // rollingtime=0 no hay rotación (emite flowOf(0) y se queda en el índice
                        // 0), y la pantalla de ajustes puede activar el segundo campo sin darle
                        // duración — activo pero inalcanzable.
                        val rotates = rollingtime(currentSetting).time > 0L
                        val secondFieldFlow = when {
                            config.preview -> previewFlow()
                            !(rotates && secondaryField.isactive) -> flowOf(StreamState.NotAvailable)
                            else -> karooSystem.getFieldFlow(
                                secondaryField,
                                headwindFlow,
                                generalSetting,
                                context = context, isCancelledProvider = { isCancelled.get() }
                            )
                        }
                        val thirdFieldFlow = when {
                            config.preview -> previewFlow()
                            !(rotates && thirdField.isactive) -> flowOf(StreamState.NotAvailable)
                            else -> karooSystem.getFieldFlow(
                                thirdField,
                                headwindFlow,
                                generalSetting,
                                context = context, isCancelledProvider = { isCancelled.get() }
                            )
                        }

                        combine(
                            firstFieldFlow,
                            secondFieldFlow,
                            thirdFieldFlow
                        ) { firstField, secondField, thirdField ->
                            Triple(firstField, secondField, thirdField)
                        }.map { (firstFieldState, secondFieldState, thirdFieldState) ->
                            Triple(firstFieldState, secondFieldState, thirdFieldState) to Triple(
                                settings,
                                generalSetting,
                                cyclicIndex
                            )
                        }
                    }
                    // El perfil entra EN el flujo, no se lee por la puerta de atrás con
                    // userProfileFlow.value. Leerlo fuera de la tupla obligaba a renunciar al
                    // dedup, y aun así no arreglaba nada: un cambio de unidades o de zonas no
                    // emite por sí solo, así que se quedaba sin reflejar hasta que otro stream
                    // emitiera — indefinidamente en un campo estable. Dentro del combine, el
                    // cambio de perfil provoca render Y la tupla vuelve a ser la entrada
                    // completa del render, así que distinctUntilChanged es correcto otra vez.
                    .combine(userProfileFlow) { data, profile -> data to profile }
                    .distinctUntilChanged()
                    // conflate() descarta emisiones intermedias mientras el render está ocupado
                    // (composición o espera de ViewPacer): el siguiente pinta el estado más reciente.
                    .whileShown(sink.shown)
                    .onEach { Diag.input(diagKey) }
                    .conflate()
                    .onEach { Diag.renderStart(diagKey) }
                    .onEach { (data, userProfile) ->
                        val (fieldStates, settingsData) = data

                        if ( isCancelled.get()) {
                            Timber.d("ROLLING Skipping update, job cancelled: $extension $globalIndex")
                            return@onEach
                        }

                        if (globalIndex !in settingsData.first.indices) {
                            Timber.e("ROLLING Index out of bounds: $globalIndex, Size: ${settingsData.first.size}")
                            return@onEach
                        }

                        val (firstFieldState, secondFieldState, thirdFieldState) = fieldStates
                        val (settings, generalSetting, cyclicIndex) = settingsData

                        val field = when (cyclicIndex) {
                            0 -> firstField
                            1 -> secondField
                            2 -> thirdField
                            else -> firstField
                        }

                        val valuestream = when (cyclicIndex) {
                            0 -> firstFieldState
                            1 -> secondFieldState
                            2 -> thirdFieldState
                            else -> firstFieldState
                        }

                        val (value, iconcolor, colorzone, iszone, valueSecond) = getFieldState(
                            valuestream,
                            field(settings[globalIndex]),
                            context,
                            userProfile,
                            generalSetting.ispalettezwift
                        )

                        val (winddiff, windtext) = if (firstFieldState !is StreamState || secondFieldState !is StreamState || thirdFieldState !is StreamState) {
                            val windData = (firstFieldState as? StreamHeadWindData)
                                ?: (secondFieldState as? StreamHeadWindData)
                                ?: (thirdFieldState as StreamHeadWindData)
                            windData.diff to convertWindSpeed(windData.windSpeed, userProfile.preferredUnit.distance).roundToInt().toString()
                        } else 0.0 to ""

                        val selector: Boolean = valuestream is StreamState

                        try {
                            if (isCancelled.get()) {
                                Timber.d("ROLLING Skipping composition, job cancelled: $extension $globalIndex")
                                return@onEach
                            }
                            withContext(Dispatchers.Main) {
                                if (isCancelled.get()) return@withContext
                                val newView = glance.compose(context, DpSize.Unspecified) {
                                    RollingFieldScreen(
                                        value,
                                        isIntField(field(settings[globalIndex]).kaction, false, false, generalSetting.distanceWithDecimals),
                                        field(settings[globalIndex]).kaction,
                                        iconcolor,
                                        colorzone,
                                        getEffectiveFieldSize(config.gridSize.second, config.textSize),
                                        isKaroo,
                                        generalSetting.iscenteralign,
                                        windtext,
                                        winddiff.roundToInt(),
                                        baseBitmap,
                                        selector,
                                        config.textSize,
                                        iszone,
                                        config.preview,
                                        valueSecond,
                                        fieldState = valuestream as? StreamState
                                    )
                                }.remoteViews
                                //Timber.d("ROLLING Updating view: $extension $index cyclic: $cyclicIndex value: $value ")
                                pacer.awaitSlot()
                                if (!isCancelled.get()) { sink.updateView(newView); pacer.mark(); Diag.rendered(diagKey); pacer.awaitSlot() }
                            }
                        } catch (e: CancellationException) {
                            throw e   // cancelación de la vista (p.ej. durante pacer.awaitSlot): no es un error
                        } catch (e: Exception) {
                            Timber.e(e, "ROLLING Error composing/updating view: $extension $index")
                        }
                    }
                    .catch { e ->
                        if (e is CancellationException) {
                            Timber.d("ROLLING View update cancelled normally: $extension $globalIndex")
                        } else {
                            Timber.e(e, "ROLLING Error composing/updating view: $extension $globalIndex")
                            if (coroutineContext.isActive && !isCancelled.get()) {
                                throw e
                            }
                        }    }
                    .retryWhen { cause, attempt ->

                        when {
                            // No reintentar si es cancelación del emitter
                            cause is CancellationException && isCancelled.get() -> {
                                Timber.d("ROLLING No se reintenta el flujo cancelado por el emitter: $extension $globalIndex")
                                false
                            }

                            attempt > 3  ->{
                                Timber.e(
                                    cause,
                                    "Error collecting Rolling flow, stopping.. (attempt $attempt) Cause: $cause "
                                )
                                // cleanupJobs()
                                delay(Delay.RETRY_LONG.time)
                                // startView(context, config, emitter)
                                true
                            } else ->{
                                Timber.e(
                                    cause,
                                    "Error collecting Rolling flow, retrying... (attempt $attempt) Cause: $cause "
                                )
                                delay(Delay.RETRY_SHORT.time)
                                true
                            }
                        }
                    }
                    .launchIn(scope)
            } catch (e: DeadObjectException) {
                    Timber.e(e, "ROLLING Dead object en vista principal, parando")
                    scope.cancel()

            } catch (e: Exception) {
                Timber.e(e, "ROLLING ViewJob error: $extension $index ")


            }
        }

        sink.setCancellable {
            try {
                // Ignorar cancelación inmediata si estamos en modo preview (Profile)
                Timber.d("CANCEL ROLLING config.preview=%s", config.preview)
                if (config.preview) {
                    Timber.w("Emitter.setCancellable ignored because config.preview=true (profile/preview). extension=$extension index=$index")
                    // Cancelar el scope aquí mismo dejaba el editor de perfiles en blanco, así que no se
                    // cancela en el acto — pero tampoco puede no cancelarse nunca: así quedaba un previewFlow
                    // por datatype emitiendo cada 2s y componiendo Glance contra un emitter muerto durante el
                    // resto de la sesión. Se apaga con margen: si el editor sigue vivo volverá a llamar a
                    // startView y ese preview nuevo sustituye a este antes de que expire la gracia.
                    scope.launch {
                        delay(Delay.PREVIEW_GRACE.time)
                        Timber.d("Preview scope self-cancel tras gracia: $extension $index")
                        scope.cancel()
                    }
                    return@setCancellable
                }

                Timber.d("Cancelando todos los jobs y flujos")
                isCancelled.set(true)
                Diag.fieldStop(diagKey)
                ViewState.setCancelled(true)

                configjob.cancel()
                viewjob.cancel()
                scope.cancel()
                scopeJob.cancel()


            } catch (_: CancellationException) {

            } catch (e: Exception) {
                Timber.e(e, "Error during view cancellation ")
            }
        }
    }
}