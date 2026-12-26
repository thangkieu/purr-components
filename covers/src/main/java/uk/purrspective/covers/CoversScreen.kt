package uk.purrspective.covers

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import kotlin.math.roundToInt

/**
 * Your covers, on a screen of their own: pick which one shows, place, reorder or remove them, add more,
 * and choose how they look, how often they change and what a tap does. The preview stays at the top, so
 * you see Dim and Blur change while you slide.
 *
 * Colours and type come from the app's [MaterialTheme]. Messages and Undo come from [CoverMessages].
 *
 * @param loaded the cover on show, from [rememberLoadedCover].
 * @param viewAspect the shape of the real cover, as width divided by height.
 */
@Composable
fun CoversScreen(
    state: CoverState,
    loaded: LoadedCover?,
    viewAspect: Float,
    files: CoverFiles,
    actions: CoverActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val style = state.style
    // What the sliders say while a finger is on them. It is saved when you let go.
    var dim by remember(style.dim) { mutableFloatStateOf(style.dim) }
    var blur by remember(style.blur) { mutableFloatStateOf(style.blur) }
    var isPlacing by remember { mutableStateOf(false) }
    val pickCovers = rememberCoverPicker(actions::add)
    val shown = loaded?.takeIf { state.showing != null }

    Surface(color = MaterialTheme.colorScheme.background, modifier = modifier.fillMaxSize().testTag("covers_screen")) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("covers_back_button")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.covers_back))
                }
                Text(
                    stringResource(R.string.covers_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() }
                )
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val screenWidth = maxWidth
                val sideBySide = maxWidth > maxHeight * 1.2f
                val preview = @Composable { room: DpSize ->
                    val width = min(room.width, room.height * viewAspect)
                    PinnedPreview(
                        shown = shown,
                        style = style.copy(dim = dim, blur = blur),
                        scale = width / screenWidth,
                        modifier = Modifier.size(width, width / viewAspect)
                    )
                }
                val options = @Composable { optionsModifier: Modifier ->
                    Options(
                        state = state,
                        canAdjust = shown?.still != null,
                        dim = dim,
                        blur = blur,
                        files = files,
                        actions = actions,
                        onDim = { dim = it },
                        onBlur = { blur = it },
                        onPick = pickCovers,
                        onAdjust = { isPlacing = true },
                        modifier = optionsModifier
                    )
                }
                if (sideBySide) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.padding(start = 20.dp, bottom = 20.dp)) {
                            preview(DpSize(screenWidth * 0.42f, this@BoxWithConstraints.maxHeight - 40.dp))
                        }
                        options(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp)) {
                            preview(DpSize(screenWidth - 40.dp, (this@BoxWithConstraints.maxHeight * 0.34f).coerceIn(110.dp, 360.dp)))
                        }
                        options(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }

    if (isPlacing && shown?.still != null) {
        PlaceCoverDialog(
            cover = shown.cover,
            still = shown.still,
            style = style,
            viewAspect = viewAspect,
            onDismiss = { isPlacing = false },
            onSave = { placed ->
                isPlacing = false
                actions.place(placed)
            }
        )
    }
}

/** The cover on show in the shape it has on the homepage. Another cover fades in, as it does there. */
@Composable
private fun PinnedPreview(shown: LoadedCover?, style: HomeCoverStyle, scale: Float, modifier: Modifier) {
    val description = stringResource(R.string.covers_cd_preview)
    val fadeMs = if (rememberAnimationsDisabled()) 0 else 700
    AnimatedContent(
        targetState = shown,
        contentKey = { it?.cover?.id },
        transitionSpec = { fadeIn(tween(fadeMs)) togetherWith fadeOut(tween(1, delayMillis = fadeMs)) },
        label = "covers_preview",
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .testTag("covers_preview")
    ) { current ->
        if (current?.still != null) {
            CoverPreview(
                still = current.still,
                cover = current.cover,
                style = style,
                scale = scale,
                modifier = Modifier.fillMaxSize().semantics {
                    role = Role.Image
                    contentDescription = description
                }
            )
        } else {
            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                if (current == null) Hint(stringResource(R.string.covers_preview_empty))
            }
        }
    }
}

/** Everything below the preview. */
@Composable
private fun Options(
    state: CoverState,
    canAdjust: Boolean,
    dim: Float,
    blur: Float,
    files: CoverFiles,
    actions: CoverActions,
    onDim: (Float) -> Unit,
    onBlur: (Float) -> Unit,
    onPick: () -> Unit,
    onAdjust: () -> Unit,
    modifier: Modifier
) {
    val covers = state.covers
    val showing = state.showing
    val style = state.style
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            // Room for a message such as Undo, so it never hides the last option.
            .padding(top = 4.dp, bottom = 80.dp)
            .testTag("covers_options")
    ) {
        CoverGrid(covers, showing?.id, files, onPick, actions::show, actions::move)
        if (covers.size > 1) Hint(stringResource(R.string.covers_hint_reorder))
        if (showing != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onAdjust,
                    enabled = canAdjust,
                    modifier = Modifier.weight(1f).testTag("home_cover_adjust")
                ) {
                    Text(stringResource(R.string.covers_adjust))
                }
                TextButton(
                    onClick = { actions.remove(showing.id) },
                    modifier = Modifier.testTag("home_cover_remove")
                ) {
                    Text(stringResource(R.string.covers_remove), color = MaterialTheme.colorScheme.error)
                }
            }
            LookControls(style, dim, blur, onDim, onBlur, actions::updateStyle)
            Heading(stringResource(R.string.covers_tap_title))
            Choices(CoverTap.entries, style.tap, { it.label }) { tap -> actions.updateStyle { it.copy(tap = tap) } }
            if (covers.size == 1 && style.tap == CoverTap.NEXT) Hint(stringResource(R.string.covers_hint_tap_one))
        }
        if (covers.size > 1) {
            Heading(stringResource(R.string.covers_change_title))
            Choices(CoverChange.entries, state.change, { it.label }, actions::setChange)
        }
        Hint(
            stringResource(
                R.string.covers_hint_videos,
                CoverVideoImporter.MAX_SECONDS,
                stringResource(R.string.covers_app_name)
            )
        )
    }
}

/** Dim, blur and matching colours. */
@Composable
private fun LookControls(
    style: HomeCoverStyle,
    dim: Float,
    blur: Float,
    onDim: (Float) -> Unit,
    onBlur: (Float) -> Unit,
    onStyle: ((HomeCoverStyle) -> HomeCoverStyle) -> Unit
) {
    Heading(stringResource(R.string.covers_look_title))
    LookSlider(
        label = stringResource(R.string.covers_dim),
        value = dim,
        valueText = "${(dim * 100).roundToInt()}%",
        range = 0f..HomeCoverStyle.MAX_DIM,
        steps = 0,
        tag = "home_cover_dim",
        onValue = onDim,
        onDone = { onStyle { it.copy(dim = dim) } }
    )
    if (canBlurCover) {
        val names = listOf(R.string.covers_blur_off, R.string.covers_blur_light, R.string.covers_blur_medium, R.string.covers_blur_strong)
        LookSlider(
            label = stringResource(R.string.covers_blur),
            value = blur,
            valueText = stringResource(names[(blur * 3f).roundToInt().coerceIn(0, 3)]),
            range = 0f..1f,
            steps = 2,
            tag = "home_cover_blur",
            onValue = onBlur,
            onDone = { onStyle { it.copy(blur = blur) } }
        )
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = style.matchColours, role = Role.Switch) { on -> onStyle { it.copy(matchColours = on) } }
            .testTag("home_cover_match_colours")
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.covers_match_title), style = MaterialTheme.typography.titleMedium)
            Hint(stringResource(R.string.covers_match_body))
        }
        Switch(checked = style.matchColours, onCheckedChange = null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LookSlider(
    label: String,
    value: Float,
    valueText: String,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    tag: String,
    onValue: (Float) -> Unit,
    onDone: () -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                valueText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Slider(
            value = value,
            onValueChange = onValue,
            onValueChangeFinished = onDone,
            valueRange = range,
            steps = steps,
            // The value is written out above, so the track needs no dots for its stops and its end.
            track = { slider -> SliderDefaults.Track(slider, drawStopIndicator = null, drawTick = { _, _ -> }) },
            modifier = Modifier
                .semantics {
                    contentDescription = label
                    stateDescription = valueText
                }
                .testTag(tag)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choices(options: List<T>, chosen: T, label: (T) -> Int, onChoose: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == chosen,
                onClick = { onChoose(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                icon = {}
            ) { Text(stringResource(label(option)), maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}
