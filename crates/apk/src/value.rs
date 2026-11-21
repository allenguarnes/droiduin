//! `Res_value`: a typed 32-bit value, plus the complex encodings used by
//! dimensions and fractions (`COMPLEX_*` in AOSP `ResourceTypes.h`, applied as
//! in `android.util.TypedValue`).

use crate::chunk::{u8_at, u32_at};
use crate::{Error, Result};

/// A raw `Res_value`: data type and data, exactly as stored.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct Value {
    pub data_type: u8,
    pub data: u32,
}

impl Value {
    pub const TYPE_NULL: u8 = 0x00;
    pub const TYPE_REFERENCE: u8 = 0x01;
    pub const TYPE_ATTRIBUTE: u8 = 0x02;
    pub const TYPE_STRING: u8 = 0x03;
    pub const TYPE_FLOAT: u8 = 0x04;
    pub const TYPE_DIMENSION: u8 = 0x05;
    pub const TYPE_FRACTION: u8 = 0x06;
    pub const TYPE_DYNAMIC_REFERENCE: u8 = 0x07;
    pub const TYPE_DYNAMIC_ATTRIBUTE: u8 = 0x08;
    pub const TYPE_INT_DEC: u8 = 0x10;
    pub const TYPE_INT_HEX: u8 = 0x11;
    pub const TYPE_INT_BOOLEAN: u8 = 0x12;
    pub const TYPE_INT_COLOR_ARGB8: u8 = 0x1c;
    pub const TYPE_INT_COLOR_RGB8: u8 = 0x1d;
    pub const TYPE_INT_COLOR_ARGB4: u8 = 0x1e;
    pub const TYPE_INT_COLOR_RGB4: u8 = 0x1f;

    /// `TYPE_NULL` data: undefined vs. explicitly empty (`@empty`).
    pub const DATA_NULL_UNDEFINED: u32 = 0;
    pub const DATA_NULL_EMPTY: u32 = 1;

    /// Reads the 8-byte `Res_value` at `d[off..]`; `base` is `d`'s absolute offset.
    pub(crate) fn parse(d: &[u8], off: usize, base: usize) -> Result<Value> {
        match (u8_at(d, off + 3), u32_at(d, off + 4)) {
            (Some(data_type), Some(data)) => Ok(Value { data_type, data }),
            _ => Err(Error::new("truncated Res_value", base + off)),
        }
    }

    /// The value decoded by type.
    pub fn typed(&self) -> Typed {
        let d = self.data;
        match self.data_type {
            Self::TYPE_NULL if d == Self::DATA_NULL_EMPTY => Typed::Empty,
            Self::TYPE_NULL => Typed::Null,
            Self::TYPE_REFERENCE => Typed::Reference(d),
            Self::TYPE_ATTRIBUTE => Typed::Attribute(d),
            Self::TYPE_STRING => Typed::String(d),
            Self::TYPE_FLOAT => Typed::Float(f32::from_bits(d)),
            Self::TYPE_DIMENSION => Typed::Dimension(Dimension::from_complex(d)),
            Self::TYPE_FRACTION => Typed::Fraction(Fraction::from_complex(d)),
            Self::TYPE_DYNAMIC_REFERENCE => Typed::DynamicReference(d),
            Self::TYPE_DYNAMIC_ATTRIBUTE => Typed::DynamicAttribute(d),
            Self::TYPE_INT_DEC => Typed::IntDec(d as i32),
            Self::TYPE_INT_HEX => Typed::IntHex(d),
            Self::TYPE_INT_BOOLEAN => Typed::Boolean(d != 0),
            Self::TYPE_INT_COLOR_ARGB8 => Typed::ColorArgb8(d),
            Self::TYPE_INT_COLOR_RGB8 => Typed::ColorRgb8(d),
            Self::TYPE_INT_COLOR_ARGB4 => Typed::ColorArgb4(d),
            Self::TYPE_INT_COLOR_RGB4 => Typed::ColorRgb4(d),
            _ => Typed::Unknown(*self),
        }
    }
}

/// A [`Value`] decoded by its data type. Colors carry the expanded `0xAARRGGBB`
/// (aapt2 stores it expanded; the variant records the source notation).
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Typed {
    Null,
    Empty,
    Reference(u32),
    Attribute(u32),
    /// Index into the owning file's global string pool.
    String(u32),
    Float(f32),
    Dimension(Dimension),
    Fraction(Fraction),
    DynamicReference(u32),
    DynamicAttribute(u32),
    IntDec(i32),
    IntHex(u32),
    Boolean(bool),
    ColorArgb8(u32),
    ColorRgb8(u32),
    ColorArgb4(u32),
    ColorRgb4(u32),
    Unknown(Value),
}

/// Value of a complex number: 24-bit signed mantissa scaled by the radix in bits 4-5.
pub(crate) fn complex_to_float(complex: u32) -> f32 {
    const MANTISSA_MULT: f32 = 1.0 / 256.0;
    const RADIX_MULTS: [f32; 4] = [
        MANTISSA_MULT,
        MANTISSA_MULT / (1 << 7) as f32,
        MANTISSA_MULT / (1 << 15) as f32,
        MANTISSA_MULT / (1 << 23) as f32,
    ];
    (complex & 0xffff_ff00) as i32 as f32 * RADIX_MULTS[(complex >> 4 & 3) as usize]
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DimensionUnit {
    Px,
    Dip,
    Sp,
    Pt,
    In,
    Mm,
    /// Units 6-15 are undefined.
    Unknown(u8),
}

/// A decoded `TYPE_DIMENSION` value.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Dimension {
    pub value: f32,
    pub unit: DimensionUnit,
}

impl Dimension {
    pub fn from_complex(complex: u32) -> Dimension {
        let unit = match complex & 0xf {
            0 => DimensionUnit::Px,
            1 => DimensionUnit::Dip,
            2 => DimensionUnit::Sp,
            3 => DimensionUnit::Pt,
            4 => DimensionUnit::In,
            5 => DimensionUnit::Mm,
            u => DimensionUnit::Unknown(u as u8),
        };
        Dimension {
            value: complex_to_float(complex),
            unit,
        }
    }

    /// Pixels for display metrics, as `TypedValue.applyDimension` (linear `sp`
    /// scaling). Unknown units yield 0.
    pub fn to_px(&self, density: f32, scaled_density: f32, xdpi: f32) -> f32 {
        let v = self.value;
        match self.unit {
            DimensionUnit::Px => v,
            DimensionUnit::Dip => v * density,
            DimensionUnit::Sp => v * scaled_density,
            DimensionUnit::Pt => v * xdpi / 72.0,
            DimensionUnit::In => v * xdpi,
            DimensionUnit::Mm => v * xdpi / 25.4,
            DimensionUnit::Unknown(_) => 0.0,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FractionUnit {
    /// `%`: relative to the base size.
    Base,
    /// `%p`: relative to the parent size.
    Parent,
    Unknown(u8),
}

/// A decoded `TYPE_FRACTION` value; `value` is the fraction (`50%` is 0.5).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Fraction {
    pub value: f32,
    pub unit: FractionUnit,
}

impl Fraction {
    pub fn from_complex(complex: u32) -> Fraction {
        let unit = match complex & 0xf {
            0 => FractionUnit::Base,
            1 => FractionUnit::Parent,
            u => FractionUnit::Unknown(u as u8),
        };
        Fraction {
            value: complex_to_float(complex),
            unit,
        }
    }

    /// The fraction applied as `TypedValue.complexToFraction`. Unknown units yield 0.
    pub fn resolve(&self, base: f32, parent: f32) -> f32 {
        match self.unit {
            FractionUnit::Base => self.value * base,
            FractionUnit::Parent => self.value * parent,
            FractionUnit::Unknown(_) => 0.0,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Encodes like aapt2: radix 23p0 for integers, else the smallest radix that fits.
    fn complex(mantissa: i32, radix: u32, unit: u32) -> u32 {
        ((mantissa as u32) << 8) | (radix << 4) | unit
    }

    #[test]
    fn dimension_decoding() {
        let d = Dimension::from_complex(complex(48, 0, 1));
        assert_eq!(
            d,
            Dimension {
                value: 48.0,
                unit: DimensionUnit::Dip
            }
        );
        assert_eq!(d.to_px(2.0, 3.0, 320.0), 96.0);
        // 24sp as aapt2 writes it (0x1802).
        assert_eq!(
            Dimension::from_complex(0x1802),
            Dimension {
                value: 24.0,
                unit: DimensionUnit::Sp
            }
        );
        // 0.5px: radix 0p23, mantissa 0.5 * 2^23.
        let half = Dimension::from_complex(complex(1 << 22, 3, 0));
        assert_eq!(half.value, 0.5);
        // Negative mantissa keeps its sign.
        assert_eq!(Dimension::from_complex(complex(-4, 0, 0)).value, -4.0);
        assert_eq!(
            Dimension {
                value: 72.0,
                unit: DimensionUnit::Pt
            }
            .to_px(1.0, 1.0, 160.0),
            160.0
        );
    }

    #[test]
    fn fraction_decoding() {
        // 65% as stored in framework-res: 0.65 in radix 0p23.
        let f = Fraction::from_complex(complex((0.65 * (1 << 23) as f64) as i32, 3, 0));
        assert!((f.value - 0.65).abs() < 1e-6);
        assert_eq!(f.unit, FractionUnit::Base);
        let p = Fraction::from_complex(complex(1 << 22, 3, 1));
        assert_eq!(p.resolve(10.0, 200.0), 100.0);
    }

    #[test]
    fn typed_values() {
        let v = |data_type, data| Value { data_type, data }.typed();
        assert_eq!(v(0, 0), Typed::Null);
        assert_eq!(v(0, 1), Typed::Empty);
        assert_eq!(v(1, 0x7f02_0000), Typed::Reference(0x7f02_0000));
        assert_eq!(v(2, 0x0101_0001), Typed::Attribute(0x0101_0001));
        assert_eq!(v(3, 7), Typed::String(7));
        assert_eq!(v(4, 1.5f32.to_bits()), Typed::Float(1.5));
        assert_eq!(v(0x10, -1i32 as u32), Typed::IntDec(-1));
        assert_eq!(v(0x11, 0x11), Typed::IntHex(0x11));
        assert_eq!(v(0x12, 0xffff_ffff), Typed::Boolean(true));
        assert_eq!(v(0x1c, 0xffaa_aaaa), Typed::ColorArgb8(0xffaa_aaaa));
        assert_eq!(v(0x1f, 0xff11_2233), Typed::ColorRgb4(0xff11_2233));
        assert!(matches!(v(0x30, 0), Typed::Unknown(_)));
    }
}
