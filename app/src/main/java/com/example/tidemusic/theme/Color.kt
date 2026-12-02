package com.example.tidemusic.theme

import androidx.compose.ui.graphics.Color

// ═══════════════════════════════════════════════════════════════════════════════
//  UI STYLE PALETTES
//  Each style defines a coherent set of surface / accent / text / effect colors.
//  Custom RGB picker overrides layer on top of whatever style is active.
// ═══════════════════════════════════════════════════════════════════════════════

// ── 1. AMOLED DARK ─────────────────────────────────────────────────────────────
// True black background for OLED screens. The original Tide Music look.

/** App background — true black for OLED displays. */
val Background = Color(0xFF000000)
/** Cards, sheets, nav bar — very dark grey, just one notch above black. */
val Surface = Color(0xFF0D0D0D)
/** Elevated surface — player controls, dialogs, bottom sheets. */
val SurfaceElevated = Color(0xFF141414)
/** Outline / divider hairlines — subtle dark grey. */
val Outline = Color(0xFF1E1E1E)
/** Text primary — pure white for maximum contrast on black. */
val TextPrimary = Color(0xFFFFFFFF)
/** Text secondary — muted cool grey for metadata, timestamps. */
val TextSecondary = Color(0xFF808080)
/** Accent — cool electric blue, vivid against true black. */
val Accent = Color(0xFF0781FA)
/** Accent pressed/variant — deeper blue for pressed states. */
val AccentVariant = Color(0xFF0564C4)
/** Error / delete — vivid red, high contrast on black. */
val Error = Color(0xFFEF4444)

// ── 2. AIRY LIGHT ──────────────────────────────────────────────────────────────
// Warm, minimalist paper-white with soft terracotta / coral accents.

val AiryBackground = Color(0xFFFAFAF7)        // warm paper-white
val AirySurface = Color(0xFFF4F3EF)            // slightly warm off-white cards
val AirySurfaceElevated = Color(0xFFECEBE6)    // elevated cards, dialogs
val AiryOutline = Color(0xFFDDD9D2)            // warm grey dividers
val AiryTextPrimary = Color(0xFF1A1A1A)        // near-black text
val AiryTextSecondary = Color(0xFF7A7570)       // warm grey metadata
val AiryAccent = Color(0xFFE8634A)             // terracotta / coral
val AiryAccentVariant = Color(0xFFD04E37)       // deeper terracotta pressed
val AiryGradientStart = Color(0xFFFDF0EB)      // soft peach for gradients
val AiryGradientEnd = Color(0xFFF4E8E0)        // warm blush

// ── 3. MIDNIGHT AURORA ─────────────────────────────────────────────────────────
// Deep navy with animated aurora-inspired cyan-to-violet gradient shimmer.

val AuroraBackground = Color(0xFF0A1628)       // deep navy
val AuroraSurface = Color(0xFF0F1E35)          // dark sapphire cards
val AuroraSurfaceElevated = Color(0xFF162744)   // elevated panels
val AuroraOutline = Color(0xFF1E3356)          // navy-blue dividers
val AuroraTextPrimary = Color(0xFFE8ECF4)       // cool white text
val AuroraTextSecondary = Color(0xFF7B8FA8)     // steel blue metadata
val AuroraAccent = Color(0xFF36D1DC)           // bright cyan
val AuroraAccentVariant = Color(0xFF5B86E5)     // violet-blue pressed
val AuroraGradientStart = Color(0xFF36D1DC)    // cyan (aurora start)
val AuroraGradientMid = Color(0xFF5B86E5)      // indigo (aurora mid)
val AuroraGradientEnd = Color(0xFF9B59B6)      // soft violet (aurora end)

// ── 4. WARM VINYL ──────────────────────────────────────────────────────────────
// Rich espresso tones with golden amber accents — retro vinyl warmth.

val VinylBackground = Color(0xFF1A1210)        // deep espresso
val VinylSurface = Color(0xFF231A16)           // dark mocha cards
val VinylSurfaceElevated = Color(0xFF2D221D)   // elevated walnut panels
val VinylOutline = Color(0xFF3D302A)           // brown-tinted dividers
val VinylTextPrimary = Color(0xFFF5E6D3)        // warm cream text
val VinylTextSecondary = Color(0xFF9C8A7B)      // dusty tan metadata
val VinylAccent = Color(0xFFD4A854)            // golden amber
val VinylAccentVariant = Color(0xFFB88D3A)      // deeper gold pressed
val VinylGradientStart = Color(0xFF3D2F22)     // warm chocolate gradient
val VinylGradientEnd = Color(0xFF1A1210)       // fade to espresso

// ── Legacy light palette (kept for backward compat with the dark-mode toggle) ─
val LightBackground = Color(0xFFFFFFFF)
val LightSurface = Color(0xFFFAFAFA)
val LightSurfaceElevated = Color(0xFFF2F2F2)
val LightOutline = Color(0xFFE0E0E0)
val LightTextPrimary = Color(0xFF000000)
val LightTextSecondary = Color(0xFF6B6B6B)
val LightAccent = Color(0xFF0781FA)
val LightAccentVariant = Color(0xFF0564C4)
