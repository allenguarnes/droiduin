// Copyright 2022 Google LLC
// Copyright (C) 2024 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
//
// Derived from Material Color Utilities as shipped in AOSP external/libmonet
// dynamiccolor/{MaterialDynamicColors,ToneDeltaPair,TonePolarity}.java, and from AOSP
// frameworks/libs/systemui monet/src/com/android/systemui/monet/{DynamicColors,
// CustomDynamicColors}.java @ android-15.0.0_r36.

//! The Material 3 color roles Android 15 publishes as framework-res colors: each role's
//! palette, base tone, contrast constraints and resource name.
//!
//! Only the tonal-spot, non-fidelity branches are kept. SystemUI always builds the system
//! scheme with `isExtendedFidelity = Flags.COLOR_FIDELITY`, an unreleased (off) flag, and the
//! monochrome/fidelity/content variants never reach this crate.

use super::contrast::ContrastCurve;

/// Which of the scheme's tonal palettes a role draws from.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Pal {
    Primary,
    Secondary,
    Tertiary,
    Neutral,
    NeutralVariant,
    Error,
}

/// A base tone: fixed, or following a contrast curve.
#[derive(Debug, Clone, Copy)]
pub(super) enum Level {
    Tone(f64),
    Curve(ContrastCurve),
}

#[derive(Debug, Clone, Copy)]
pub(super) enum BaseTone {
    /// `(light, dark)`.
    Mode(Level, Level),
    /// The tone of the palette's key color.
    KeyColor,
}

/// The color a role must contrast with.
#[derive(Debug, Clone, Copy)]
pub(super) enum Bg {
    Role(Role),
    /// `MaterialDynamicColors.highestSurface`: surface_bright in dark, surface_dim in light.
    HighestSurface,
}

/// `TonePolarity`: which member of a [`Pair`] sits nearer the background.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Polarity {
    /// `a` is nearer in dark mode, `b` in light mode.
    Darker,
    /// `a` is nearer in light mode, `b` in dark mode.
    Lighter,
    /// `a` is always nearer.
    Nearer,
}

/// `ToneDeltaPair`: two roles kept at least `delta` tones apart.
#[derive(Debug, Clone, Copy)]
pub(super) struct Pair {
    pub a: Role,
    pub b: Role,
    pub delta: f64,
    pub polarity: Polarity,
    pub stay_together: bool,
}

/// `DynamicColor`'s definition, minus the per-scheme cache.
#[derive(Debug, Clone, Copy)]
pub(super) struct Spec {
    /// SystemUI's resource name stem (`system_<name>[_light|_dark]`).
    pub name: &'static str,
    pub palette: Pal,
    pub tone: BaseTone,
    pub is_background: bool,
    pub background: Option<Bg>,
    pub second_background: Option<Role>,
    pub curve: Option<ContrastCurve>,
    pub pair: Option<Pair>,
    /// Alpha as `(light, dark)` fractions; opaque when `None`.
    pub opacity: Option<(f64, f64)>,
}

impl Spec {
    /// `DynamicColor.fromPalette`: no contrast constraint.
    const fn new(name: &'static str, palette: Pal, tone: BaseTone) -> Spec {
        Spec {
            name,
            palette,
            tone,
            is_background: false,
            background: None,
            second_background: None,
            curve: None,
            pair: None,
            opacity: None,
        }
    }

    const fn background(mut self) -> Spec {
        self.is_background = true;
        self
    }

    const fn on(mut self, bg: Bg, curve: [f64; 4]) -> Spec {
        self.background = Some(bg);
        self.curve = Some(ContrastCurve(curve));
        self
    }

    /// A contrast curve without a background: only read when the role is the other member of
    /// a [`Pair`].
    const fn curve(mut self, curve: [f64; 4]) -> Spec {
        self.curve = Some(ContrastCurve(curve));
        self
    }

    const fn second(mut self, bg: Role) -> Spec {
        self.second_background = Some(bg);
        self
    }

    const fn pair(mut self, a: Role, b: Role, delta: f64, polarity: Polarity) -> Spec {
        self.pair = Some(Pair {
            a,
            b,
            delta,
            polarity,
            stay_together: false,
        });
        self
    }

    /// A fixed-color pair: `LIGHTER`, staying together across the 50-59 zone.
    const fn fixed_pair(mut self, a: Role, b: Role) -> Spec {
        self.pair = Some(Pair {
            a,
            b,
            delta: 10.0,
            polarity: Polarity::Lighter,
            stay_together: true,
        });
        self
    }

    const fn opacity(mut self, light: f64, dark: f64) -> Spec {
        self.opacity = Some((light, dark));
        self
    }
}

const fn tone(light: f64, dark: f64) -> BaseTone {
    BaseTone::Mode(Level::Tone(light), Level::Tone(dark))
}

const fn curves(light: [f64; 4], dark: [f64; 4]) -> BaseTone {
    BaseTone::Mode(
        Level::Curve(ContrastCurve(light)),
        Level::Curve(ContrastCurve(dark)),
    )
}

const fn curve_light(light: [f64; 4], dark: f64) -> BaseTone {
    BaseTone::Mode(Level::Curve(ContrastCurve(light)), Level::Tone(dark))
}

const fn curve_dark(light: f64, dark: [f64; 4]) -> BaseTone {
    BaseTone::Mode(Level::Tone(light), Level::Curve(ContrastCurve(dark)))
}

const HIGHEST: Bg = Bg::HighestSurface;
const fn bg(role: Role) -> Bg {
    Bg::Role(role)
}

// Contrast curves shared by many roles.
const ON_COLOR: [f64; 4] = [4.5, 7.0, 11.0, 21.0];
const ON_CONTAINER: [f64; 4] = [3.0, 4.5, 7.0, 11.0];
const ACCENT: [f64; 4] = [3.0, 4.5, 7.0, 7.0];
const CONTAINER: [f64; 4] = [1.0, 1.0, 3.0, 4.5];
const NONE: [f64; 4] = [1.0, 1.0, 1.0, 1.0];
const ON_SHADE: [f64; 4] = [1.0, 4.5, 7.0, 11.0];

/// Every role SystemUI writes into the `android` package: `MaterialDynamicColors`' public
/// roles plus SystemUI's `CustomDynamicColors`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Role {
    PrimaryPaletteKeyColor,
    SecondaryPaletteKeyColor,
    TertiaryPaletteKeyColor,
    NeutralPaletteKeyColor,
    NeutralVariantPaletteKeyColor,
    Background,
    OnBackground,
    Surface,
    SurfaceDim,
    SurfaceBright,
    SurfaceContainerLowest,
    SurfaceContainerLow,
    SurfaceContainer,
    SurfaceContainerHigh,
    SurfaceContainerHighest,
    OnSurface,
    SurfaceVariant,
    OnSurfaceVariant,
    InverseSurface,
    InverseOnSurface,
    Outline,
    OutlineVariant,
    Shadow,
    Scrim,
    SurfaceTint,
    Primary,
    OnPrimary,
    PrimaryContainer,
    OnPrimaryContainer,
    InversePrimary,
    Secondary,
    OnSecondary,
    SecondaryContainer,
    OnSecondaryContainer,
    Tertiary,
    OnTertiary,
    TertiaryContainer,
    OnTertiaryContainer,
    Error,
    OnError,
    ErrorContainer,
    OnErrorContainer,
    ControlActivated,
    ControlNormal,
    ControlHighlight,
    TextPrimaryInverse,
    TextSecondaryAndTertiaryInverse,
    TextPrimaryInverseDisableOnly,
    TextSecondaryAndTertiaryInverseDisabled,
    TextHintInverse,
    // Fixed colors.
    PrimaryFixed,
    PrimaryFixedDim,
    OnPrimaryFixed,
    OnPrimaryFixedVariant,
    SecondaryFixed,
    SecondaryFixedDim,
    OnSecondaryFixed,
    OnSecondaryFixedVariant,
    TertiaryFixed,
    TertiaryFixedDim,
    OnTertiaryFixed,
    OnTertiaryFixedVariant,
    // SystemUI CustomDynamicColors.
    WidgetBackground,
    ClockHour,
    ClockMinute,
    ClockSecond,
    WeatherTemp,
    ThemeApp,
    OnThemeApp,
    ThemeAppRing,
    ThemeNotif,
    BrandA,
    BrandB,
    BrandC,
    BrandD,
    UnderSurface,
    ShadeActive,
    OnShadeActive,
    OnShadeActiveVariant,
    ShadeInactive,
    OnShadeInactive,
    OnShadeInactiveVariant,
    ShadeDisabled,
    OverviewBackground,
}

/// Number of [`Role`]s; `Role as usize` indexes per-role tables.
pub(super) const ROLE_COUNT: usize = Role::OverviewBackground as usize + 1;

/// Roles with `_light` and `_dark` resources (`getAllDynamicColorsMapped` then
/// `getCustomColorsMapped`).
pub(super) const THEMED: [Role; 72] = {
    use Role::*;
    [
        PrimaryPaletteKeyColor,
        SecondaryPaletteKeyColor,
        TertiaryPaletteKeyColor,
        NeutralPaletteKeyColor,
        NeutralVariantPaletteKeyColor,
        Background,
        OnBackground,
        Surface,
        SurfaceDim,
        SurfaceBright,
        SurfaceContainerLowest,
        SurfaceContainerLow,
        SurfaceContainer,
        SurfaceContainerHigh,
        SurfaceContainerHighest,
        OnSurface,
        SurfaceVariant,
        OnSurfaceVariant,
        InverseSurface,
        InverseOnSurface,
        Outline,
        OutlineVariant,
        Shadow,
        Scrim,
        SurfaceTint,
        Primary,
        OnPrimary,
        PrimaryContainer,
        OnPrimaryContainer,
        InversePrimary,
        Secondary,
        OnSecondary,
        SecondaryContainer,
        OnSecondaryContainer,
        Tertiary,
        OnTertiary,
        TertiaryContainer,
        OnTertiaryContainer,
        Error,
        OnError,
        ErrorContainer,
        OnErrorContainer,
        ControlActivated,
        ControlNormal,
        ControlHighlight,
        TextPrimaryInverse,
        TextSecondaryAndTertiaryInverse,
        TextPrimaryInverseDisableOnly,
        TextSecondaryAndTertiaryInverseDisabled,
        TextHintInverse,
        WidgetBackground,
        ClockHour,
        ClockMinute,
        ClockSecond,
        WeatherTemp,
        ThemeApp,
        OnThemeApp,
        ThemeAppRing,
        ThemeNotif,
        BrandA,
        BrandB,
        BrandC,
        BrandD,
        UnderSurface,
        ShadeActive,
        OnShadeActive,
        OnShadeActiveVariant,
        ShadeInactive,
        OnShadeInactive,
        OnShadeInactiveVariant,
        ShadeDisabled,
        OverviewBackground,
    ]
};

/// Roles with a single resource, evaluated in the light scheme (`getFixedColorsMapped`).
pub(super) const FIXED: [Role; 12] = {
    use Role::*;
    [
        PrimaryFixed,
        PrimaryFixedDim,
        OnPrimaryFixed,
        OnPrimaryFixedVariant,
        SecondaryFixed,
        SecondaryFixedDim,
        OnSecondaryFixed,
        OnSecondaryFixedVariant,
        TertiaryFixed,
        TertiaryFixedDim,
        OnTertiaryFixed,
        OnTertiaryFixedVariant,
    ]
};

impl Role {
    /// The role's definition. Names already carry SystemUI's `palette_key_color_` reordering.
    pub(super) const fn spec(self) -> Spec {
        use Polarity::{Darker, Lighter, Nearer};
        use Role::*;
        match self {
            PrimaryPaletteKeyColor => Spec::new(
                "palette_key_color_primary",
                Pal::Primary,
                BaseTone::KeyColor,
            ),
            SecondaryPaletteKeyColor => Spec::new(
                "palette_key_color_secondary",
                Pal::Secondary,
                BaseTone::KeyColor,
            ),
            TertiaryPaletteKeyColor => Spec::new(
                "palette_key_color_tertiary",
                Pal::Tertiary,
                BaseTone::KeyColor,
            ),
            NeutralPaletteKeyColor => Spec::new(
                "palette_key_color_neutral",
                Pal::Neutral,
                BaseTone::KeyColor,
            ),
            NeutralVariantPaletteKeyColor => Spec::new(
                "palette_key_color_neutral_variant",
                Pal::NeutralVariant,
                BaseTone::KeyColor,
            ),
            Background => Spec::new("background", Pal::Neutral, tone(98.0, 6.0)).background(),
            OnBackground => Spec::new("on_background", Pal::Neutral, tone(10.0, 90.0))
                .on(bg(Background), [3.0, 3.0, 4.5, 7.0]),
            Surface => Spec::new("surface", Pal::Neutral, tone(98.0, 6.0)).background(),
            SurfaceDim => Spec::new(
                "surface_dim",
                Pal::Neutral,
                curve_light([87.0, 87.0, 80.0, 75.0], 6.0),
            )
            .background(),
            SurfaceBright => Spec::new(
                "surface_bright",
                Pal::Neutral,
                curve_dark(98.0, [24.0, 24.0, 29.0, 34.0]),
            )
            .background(),
            SurfaceContainerLowest => Spec::new(
                "surface_container_lowest",
                Pal::Neutral,
                curve_dark(100.0, [4.0, 4.0, 2.0, 0.0]),
            )
            .background(),
            SurfaceContainerLow => Spec::new(
                "surface_container_low",
                Pal::Neutral,
                curves([96.0, 96.0, 96.0, 95.0], [10.0, 10.0, 11.0, 12.0]),
            )
            .background(),
            SurfaceContainer => Spec::new(
                "surface_container",
                Pal::Neutral,
                curves([94.0, 94.0, 92.0, 90.0], [12.0, 12.0, 16.0, 20.0]),
            )
            .background(),
            SurfaceContainerHigh => Spec::new(
                "surface_container_high",
                Pal::Neutral,
                curves([92.0, 92.0, 88.0, 85.0], [17.0, 17.0, 21.0, 25.0]),
            )
            .background(),
            SurfaceContainerHighest => Spec::new(
                "surface_container_highest",
                Pal::Neutral,
                curves([90.0, 90.0, 84.0, 80.0], [22.0, 22.0, 26.0, 30.0]),
            )
            .background(),
            OnSurface => Spec::new("on_surface", Pal::Neutral, tone(10.0, 90.0))
                .on(HIGHEST, [4.5, 7.0, 11.0, 21.0]),
            SurfaceVariant => {
                Spec::new("surface_variant", Pal::NeutralVariant, tone(90.0, 30.0)).background()
            }
            OnSurfaceVariant => {
                Spec::new("on_surface_variant", Pal::NeutralVariant, tone(30.0, 80.0))
                    .on(HIGHEST, ON_CONTAINER)
            }
            InverseSurface => Spec::new("inverse_surface", Pal::Neutral, tone(20.0, 90.0)),
            InverseOnSurface => Spec::new("inverse_on_surface", Pal::Neutral, tone(95.0, 20.0))
                .on(bg(InverseSurface), ON_COLOR),
            Outline => Spec::new("outline", Pal::NeutralVariant, tone(50.0, 60.0))
                .on(HIGHEST, [1.5, 3.0, 4.5, 7.0]),
            OutlineVariant => Spec::new("outline_variant", Pal::NeutralVariant, tone(80.0, 30.0))
                .on(HIGHEST, CONTAINER),
            Shadow => Spec::new("shadow", Pal::Neutral, tone(0.0, 0.0)),
            Scrim => Spec::new("scrim", Pal::Neutral, tone(0.0, 0.0)),
            SurfaceTint => Spec::new("surface_tint", Pal::Primary, tone(40.0, 80.0)).background(),
            Primary => Spec::new("primary", Pal::Primary, tone(40.0, 80.0))
                .background()
                .on(HIGHEST, ACCENT)
                .pair(PrimaryContainer, Primary, 10.0, Nearer),
            OnPrimary => {
                Spec::new("on_primary", Pal::Primary, tone(100.0, 20.0)).on(bg(Primary), ON_COLOR)
            }
            PrimaryContainer => Spec::new("primary_container", Pal::Primary, tone(90.0, 30.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .pair(PrimaryContainer, Primary, 10.0, Nearer),
            OnPrimaryContainer => Spec::new("on_primary_container", Pal::Primary, tone(30.0, 90.0))
                .on(bg(PrimaryContainer), ON_CONTAINER),
            InversePrimary => Spec::new("inverse_primary", Pal::Primary, tone(80.0, 40.0))
                .on(bg(InverseSurface), ACCENT),
            Secondary => Spec::new("secondary", Pal::Secondary, tone(40.0, 80.0))
                .background()
                .on(HIGHEST, ACCENT)
                .pair(SecondaryContainer, Secondary, 10.0, Nearer),
            OnSecondary => Spec::new("on_secondary", Pal::Secondary, tone(100.0, 20.0))
                .on(bg(Secondary), ON_COLOR),
            SecondaryContainer => {
                Spec::new("secondary_container", Pal::Secondary, tone(90.0, 30.0))
                    .background()
                    .on(HIGHEST, CONTAINER)
                    .pair(SecondaryContainer, Secondary, 10.0, Nearer)
            }
            OnSecondaryContainer => {
                Spec::new("on_secondary_container", Pal::Secondary, tone(30.0, 90.0))
                    .on(bg(SecondaryContainer), ON_CONTAINER)
            }
            Tertiary => Spec::new("tertiary", Pal::Tertiary, tone(40.0, 80.0))
                .background()
                .on(HIGHEST, ACCENT)
                .pair(TertiaryContainer, Tertiary, 10.0, Nearer),
            OnTertiary => Spec::new("on_tertiary", Pal::Tertiary, tone(100.0, 20.0))
                .on(bg(Tertiary), ON_COLOR),
            TertiaryContainer => Spec::new("tertiary_container", Pal::Tertiary, tone(90.0, 30.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .pair(TertiaryContainer, Tertiary, 10.0, Nearer),
            OnTertiaryContainer => {
                Spec::new("on_tertiary_container", Pal::Tertiary, tone(30.0, 90.0))
                    .on(bg(TertiaryContainer), ON_CONTAINER)
            }
            Error => Spec::new("error", Pal::Error, tone(40.0, 80.0))
                .background()
                .on(HIGHEST, ACCENT)
                .pair(ErrorContainer, Error, 10.0, Nearer),
            OnError => Spec::new("on_error", Pal::Error, tone(100.0, 20.0)).on(bg(Error), ON_COLOR),
            ErrorContainer => Spec::new("error_container", Pal::Error, tone(90.0, 30.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .pair(ErrorContainer, Error, 10.0, Nearer),
            OnErrorContainer => Spec::new("on_error_container", Pal::Error, tone(30.0, 90.0))
                .on(bg(ErrorContainer), ON_CONTAINER),
            ControlActivated => Spec::new("control_activated", Pal::Primary, tone(90.0, 30.0)),
            ControlNormal => Spec::new("control_normal", Pal::NeutralVariant, tone(30.0, 80.0)),
            ControlHighlight => {
                Spec::new("control_highlight", Pal::Neutral, tone(0.0, 100.0)).opacity(0.12, 0.20)
            }
            TextPrimaryInverse => Spec::new("text_primary_inverse", Pal::Neutral, tone(90.0, 10.0)),
            TextSecondaryAndTertiaryInverse => Spec::new(
                "text_secondary_and_tertiary_inverse",
                Pal::NeutralVariant,
                tone(80.0, 30.0),
            ),
            TextPrimaryInverseDisableOnly => Spec::new(
                "text_primary_inverse_disable_only",
                Pal::Neutral,
                tone(90.0, 10.0),
            ),
            TextSecondaryAndTertiaryInverseDisabled => Spec::new(
                "text_secondary_and_tertiary_inverse_disabled",
                Pal::Neutral,
                tone(90.0, 10.0),
            ),
            TextHintInverse => Spec::new("text_hint_inverse", Pal::Neutral, tone(90.0, 10.0)),

            PrimaryFixed => Spec::new("primary_fixed", Pal::Primary, tone(90.0, 90.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .fixed_pair(PrimaryFixed, PrimaryFixedDim),
            PrimaryFixedDim => Spec::new("primary_fixed_dim", Pal::Primary, tone(80.0, 80.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .fixed_pair(PrimaryFixed, PrimaryFixedDim),
            OnPrimaryFixed => Spec::new("on_primary_fixed", Pal::Primary, tone(10.0, 10.0))
                .on(bg(PrimaryFixedDim), ON_COLOR)
                .second(PrimaryFixed),
            OnPrimaryFixedVariant => {
                Spec::new("on_primary_fixed_variant", Pal::Primary, tone(30.0, 30.0))
                    .on(bg(PrimaryFixedDim), ON_CONTAINER)
                    .second(PrimaryFixed)
            }
            SecondaryFixed => Spec::new("secondary_fixed", Pal::Secondary, tone(90.0, 90.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .fixed_pair(SecondaryFixed, SecondaryFixedDim),
            SecondaryFixedDim => Spec::new("secondary_fixed_dim", Pal::Secondary, tone(80.0, 80.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .fixed_pair(SecondaryFixed, SecondaryFixedDim),
            OnSecondaryFixed => Spec::new("on_secondary_fixed", Pal::Secondary, tone(10.0, 10.0))
                .on(bg(SecondaryFixedDim), ON_COLOR)
                .second(SecondaryFixed),
            OnSecondaryFixedVariant => Spec::new(
                "on_secondary_fixed_variant",
                Pal::Secondary,
                tone(30.0, 30.0),
            )
            .on(bg(SecondaryFixedDim), ON_CONTAINER)
            .second(SecondaryFixed),
            TertiaryFixed => Spec::new("tertiary_fixed", Pal::Tertiary, tone(90.0, 90.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .fixed_pair(TertiaryFixed, TertiaryFixedDim),
            TertiaryFixedDim => Spec::new("tertiary_fixed_dim", Pal::Tertiary, tone(80.0, 80.0))
                .background()
                .on(HIGHEST, CONTAINER)
                .fixed_pair(TertiaryFixed, TertiaryFixedDim),
            OnTertiaryFixed => Spec::new("on_tertiary_fixed", Pal::Tertiary, tone(10.0, 10.0))
                .on(bg(TertiaryFixedDim), ON_COLOR)
                .second(TertiaryFixed),
            OnTertiaryFixedVariant => {
                Spec::new("on_tertiary_fixed_variant", Pal::Tertiary, tone(30.0, 30.0))
                    .on(bg(TertiaryFixedDim), ON_CONTAINER)
                    .second(TertiaryFixed)
            }

            WidgetBackground => {
                Spec::new("widget_background", Pal::Primary, tone(95.0, 20.0)).background()
            }
            ClockHour => Spec::new("clock_hour", Pal::Secondary, tone(30.0, 60.0))
                .on(bg(WidgetBackground), [1.0, 4.0, 5.0, 15.0])
                .pair(ClockHour, ClockMinute, 10.0, Darker),
            ClockMinute => Spec::new("clock_minute", Pal::Primary, tone(40.0, 90.0))
                .on(bg(WidgetBackground), [1.0, 6.5, 10.0, 15.0]),
            ClockSecond => Spec::new("clock_second", Pal::Tertiary, tone(40.0, 90.0))
                .on(bg(WidgetBackground), [1.0, 5.0, 70.0, 11.0]),
            WeatherTemp => Spec::new("weather_temp", Pal::Primary, tone(55.0, 80.0))
                .on(bg(WidgetBackground), [1.0, 5.0, 70.0, 11.0]),
            ThemeApp => Spec::new("theme_app", Pal::Primary, tone(90.0, 30.0)).background(),
            OnThemeApp => Spec::new("on_theme_app", Pal::Primary, tone(40.0, 80.0))
                .on(bg(ThemeApp), [1.0, 3.0, 7.0, 10.0]),
            ThemeAppRing => Spec::new("theme_app_ring", Pal::Primary, tone(70.0, 70.0))
                .background()
                .curve(NONE),
            ThemeNotif => Spec::new("theme_notif", Pal::Tertiary, tone(80.0, 90.0))
                .on(bg(ThemeAppRing), NONE)
                .pair(ThemeNotif, ThemeAppRing, 10.0, Nearer),
            BrandA => Spec::new("brand_a", Pal::Primary, tone(40.0, 80.0))
                .background()
                .on(bg(SurfaceContainerLow), [1.0, 3.0, 7.0, 17.0])
                .pair(BrandA, BrandB, 10.0, Nearer),
            BrandB => Spec::new("brand_b", Pal::Secondary, tone(70.0, 98.0))
                .background()
                .on(bg(SurfaceContainerLow), [1.0, 3.0, 3.0, 6.0])
                .pair(BrandB, BrandC, 10.0, Nearer),
            BrandC => Spec::new("brand_c", Pal::Primary, tone(50.0, 60.0))
                .on(bg(SurfaceContainerLow), [1.0, 3.0, 4.0, 9.0])
                .pair(BrandC, BrandD, 10.0, Nearer),
            BrandD => Spec::new("brand_d", Pal::Tertiary, tone(59.0, 90.0))
                .on(bg(SurfaceContainerLow), [1.0, 3.0, 4.0, 13.0])
                .pair(BrandD, BrandA, 10.0, Nearer),
            UnderSurface => Spec::new("under_surface", Pal::Primary, tone(0.0, 0.0)).background(),
            ShadeActive => Spec::new("shade_active", Pal::Primary, tone(90.0, 90.0))
                .on(bg(UnderSurface), [1.0, 3.0, 4.5, 7.0])
                .pair(ShadeActive, ShadeInactive, 30.0, Lighter),
            OnShadeActive => Spec::new("on_shade_active", Pal::Primary, tone(10.0, 10.0))
                .on(bg(ShadeActive), ON_SHADE)
                .pair(OnShadeActive, OnShadeActiveVariant, 20.0, Nearer),
            OnShadeActiveVariant => {
                Spec::new("on_shade_active_variant", Pal::Primary, tone(30.0, 30.0))
                    .on(bg(ShadeActive), ON_SHADE)
                    .pair(OnShadeActiveVariant, OnShadeActive, 20.0, Nearer)
            }
            ShadeInactive => Spec::new("shade_inactive", Pal::Neutral, tone(20.0, 20.0))
                .background()
                .on(bg(UnderSurface), NONE)
                .pair(ShadeInactive, ShadeDisabled, 15.0, Lighter),
            OnShadeInactive => {
                Spec::new("on_shade_inactive", Pal::NeutralVariant, tone(90.0, 90.0))
                    .background()
                    .on(bg(ShadeInactive), ON_SHADE)
                    .pair(OnShadeInactive, OnShadeInactiveVariant, 10.0, Nearer)
            }
            OnShadeInactiveVariant => Spec::new(
                "on_shade_inactive_variant",
                Pal::NeutralVariant,
                tone(80.0, 80.0),
            )
            .on(bg(ShadeInactive), ON_SHADE)
            .pair(OnShadeInactiveVariant, OnShadeInactive, 10.0, Nearer),
            ShadeDisabled => {
                Spec::new("shade_disabled", Pal::Neutral, tone(4.0, 4.0)).on(bg(UnderSurface), NONE)
            }
            OverviewBackground => {
                Spec::new("overview_background", Pal::NeutralVariant, tone(80.0, 35.0)).background()
            }
        }
    }
}
