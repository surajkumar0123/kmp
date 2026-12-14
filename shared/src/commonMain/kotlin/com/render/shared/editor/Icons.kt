package com.render.shared.editor

import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.Icons as Material

/** The accent used for the logo and the main actions. */
internal val AccentBrush = Brush.linearGradient(listOf(Color(0xFF4F6BFF), Color(0xFF00BFF5)))

/** The icon for each action, so that one can be swapped in a single place. */
internal object Icons {
    val Undo = Material.AutoMirrored.Rounded.Undo
    val Redo = Material.AutoMirrored.Rounded.Redo
    val Play = Material.Rounded.PlayArrow
    val Pause = Material.Rounded.Pause
    val Previous = Material.Rounded.SkipPrevious
    val Next = Material.Rounded.SkipNext
    val Fullscreen = Material.Rounded.Fullscreen
    val Close = Material.Rounded.Close
    val Plus = Material.Rounded.Add
    val ZoomIn = Material.Rounded.ZoomIn
    val ZoomOut = Material.Rounded.ZoomOut
    val Down = Material.Rounded.KeyboardArrowDown
    val Back = Material.AutoMirrored.Rounded.ArrowBack
    val Export = Material.Rounded.IosShare
    val Done = Material.Rounded.CheckCircle
    val Error = Material.Rounded.ErrorOutline

    val Canvas = Material.Rounded.AspectRatio
    val Music = Material.Rounded.MusicNote
    val Text = Material.Rounded.TextFields
    val Sticker = Material.Rounded.EmojiEmotions
    val Filter = Material.Rounded.PhotoFilter
    val Adjust = Material.Rounded.Tune
    val Fade = Material.Rounded.Gradient
    val Split = Material.Rounded.VerticalSplit
    val Cut = Material.Rounded.ContentCut
    val Delete = Material.Rounded.DeleteOutline
    val Speed = Material.Rounded.Speed
    val Volume = Material.AutoMirrored.Rounded.VolumeUp
    val Mute = Material.AutoMirrored.Rounded.VolumeOff
    val Voice = Material.Rounded.Mic
    val Separate = Material.Rounded.GraphicEq
    val Crop = Material.Rounded.Crop
    val Rotate = Material.AutoMirrored.Rounded.RotateRight
    val Flip = Material.Rounded.Flip
    val Copy = Material.Rounded.ContentCopy
    val Left = Material.AutoMirrored.Rounded.ArrowBack
    val Right = Material.AutoMirrored.Rounded.ArrowForward
    val Select = Material.Rounded.CheckBox
    val SelectAll = Material.Rounded.SelectAll
    val NewProject = Material.Rounded.NoteAdd
    val MoveHere = Material.Rounded.PinDrop
    val Video = Material.Rounded.Movie
}
