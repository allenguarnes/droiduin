//! Numbers as English words: cardinals, ordinals, years, digit strings, money, times, dates
//! and fractions. Words are separated by spaces (`twenty four`, not `twenty-four`) so each
//! one is a dictionary lookup.

use super::lexicon::Accent;

const ONES: [&str; 20] = [
    "zero",
    "one",
    "two",
    "three",
    "four",
    "five",
    "six",
    "seven",
    "eight",
    "nine",
    "ten",
    "eleven",
    "twelve",
    "thirteen",
    "fourteen",
    "fifteen",
    "sixteen",
    "seventeen",
    "eighteen",
    "nineteen",
];
const TENS: [&str; 10] = [
    "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
];
const SCALES: [(u64, &str); 6] = [
    (1_000_000_000_000_000_000, "quintillion"),
    (1_000_000_000_000_000, "quadrillion"),
    (1_000_000_000_000, "trillion"),
    (1_000_000_000, "billion"),
    (1_000_000, "million"),
    (1_000, "thousand"),
];

fn push(out: &mut String, word: &str) {
    if !out.is_empty() {
        out.push(' ');
    }
    out.push_str(word);
}

fn below_thousand(n: u64, out: &mut String) {
    let (hundreds, rest) = (n / 100, n % 100);
    if hundreds > 0 {
        push(out, ONES[hundreds as usize]);
        push(out, "hundred");
    }
    if rest >= 20 {
        push(out, TENS[(rest / 10) as usize]);
        if rest % 10 > 0 {
            push(out, ONES[(rest % 10) as usize]);
        }
    } else if rest > 0 || hundreds == 0 {
        push(out, ONES[rest as usize]);
    }
}

/// `1234` → `one thousand two hundred thirty four`.
pub(crate) fn cardinal(mut n: u64) -> String {
    let mut out = String::new();
    if n == 0 {
        return "zero".into();
    }
    for (scale, name) in SCALES {
        if n >= scale {
            below_thousand(n / scale, &mut out);
            push(&mut out, name);
            n %= scale;
        }
    }
    if n > 0 {
        below_thousand(n, &mut out);
    }
    out
}

/// `21` → `twenty first`.
pub(crate) fn ordinal(n: u64) -> String {
    let mut words = cardinal(n);
    let last = words.rsplit(' ').next().unwrap_or_default();
    let replacement = match last {
        "one" => "first".to_owned(),
        "two" => "second".to_owned(),
        "three" => "third".to_owned(),
        "five" => "fifth".to_owned(),
        "eight" => "eighth".to_owned(),
        "nine" => "ninth".to_owned(),
        "twelve" => "twelfth".to_owned(),
        w if w.ends_with('y') => format!("{}ieth", &w[..w.len() - 1]),
        w => format!("{w}th"),
    };
    let cut = words.len() - last.len();
    words.truncate(cut);
    words.push_str(&replacement);
    words
}

/// A four-digit year: `1984` → `nineteen eighty four`, `2005` → `two thousand five`,
/// `1900` → `nineteen hundred`, `2024` → `twenty twenty four`.
pub(crate) fn year(n: u64) -> String {
    let (hi, lo) = (n / 100, n % 100);
    if !(1000..10_000).contains(&n) || n % 1000 < 10 && hi % 10 == 0 {
        return cardinal(n);
    }
    let mut out = cardinal(hi);
    match lo {
        0 => push(&mut out, "hundred"),
        1..=9 => {
            push(&mut out, "oh");
            push(&mut out, ONES[lo as usize]);
        }
        _ => below_thousand(lo, &mut out),
    }
    out
}

/// Each digit: `007` → `zero zero seven`.
pub(crate) fn digits(s: &str) -> String {
    let mut out = String::new();
    for c in s.chars().filter(char::is_ascii_digit) {
        push(&mut out, ONES[(c as u8 - b'0') as usize]);
    }
    out
}

/// A plural number word, for decades: `nineteen eighty` → `nineteen eighties`.
pub(crate) fn plural(words: &str) -> String {
    match words.strip_suffix('y') {
        Some(stem) => format!("{stem}ies"),
        None if words.ends_with('x') => format!("{words}es"),
        None => format!("{words}s"),
    }
}

pub(crate) const MONTHS: [&str; 12] = [
    "January",
    "February",
    "March",
    "April",
    "May",
    "June",
    "July",
    "August",
    "September",
    "October",
    "November",
    "December",
];

pub(crate) fn cardinal_or_digits(s: &str) -> String {
    match s.parse::<u64>() {
        Ok(n) if !(s.len() > 1 && s.starts_with('0')) && s.len() <= 15 => cardinal(n),
        _ => digits(s),
    }
}

/// An integer with optional thousands separators. A four-digit number reads as a year when
/// `year_like` (`1984`), as misaki does.
pub(crate) fn integer(s: &str, year_like: bool) -> String {
    let plain: String = s.chars().filter(|c| *c != ',').collect();
    match plain.parse::<u64>() {
        Ok(n) if year_like && plain.len() == 4 && !s.contains(',') && (1100..2100).contains(&n) => {
            year(n)
        }
        _ => cardinal_or_digits(&plain),
    }
}

/// `5.99` with units `(dollar, cent)` → `five dollars and ninety nine cents`. With
/// `scale_next` (`$5 million`) the unit comes back separately, to follow the scale word.
pub(crate) fn money(
    num: &str,
    (major, minor): (&str, &str),
    scale_next: bool,
) -> Option<(String, Option<String>)> {
    let (int, frac) = num.split_once('.').unwrap_or((num, ""));
    let int: String = int.chars().filter(|c| *c != ',').collect();
    let whole: u64 = if int.is_empty() { 0 } else { int.parse().ok()? };
    let units = |n: u64, unit: &str| {
        if n == 1 {
            unit.to_owned()
        } else if unit == "penny" {
            "pence".to_owned()
        } else {
            format!("{unit}s")
        }
    };
    if scale_next {
        let words = if frac.is_empty() {
            cardinal(whole)
        } else {
            format!("{} point {}", cardinal(whole), digits(frac))
        };
        return Some((words, Some(units(2, major))));
    }
    let cents: u64 = match frac.len() {
        0 => 0,
        1 => frac.parse::<u64>().ok()? * 10,
        2 => frac.parse().ok()?,
        _ => {
            return Some((
                format!(
                    "{} point {} {}",
                    cardinal(whole),
                    digits(frac),
                    units(2, major)
                ),
                None,
            ));
        }
    };
    let mut out = String::new();
    if whole > 0 || cents == 0 {
        out = format!("{} {}", cardinal(whole), units(whole, major));
    }
    if cents > 0 {
        if !out.is_empty() {
            out.push_str(" and ");
        }
        out.push_str(&format!("{} {}", cardinal(cents), units(cents, minor)));
    }
    Some((out, None))
}

/// `3:30` → `three thirty`, `3:05` → `three oh five`, `3:00` → `three o'clock`.
pub(crate) fn time(num: &str) -> Option<String> {
    let mut parts = num.split(':');
    let (h, m) = (parts.next()?, parts.next()?);
    let sec = parts.next();
    if parts.next().is_some() || h.is_empty() || h.len() > 2 || m.len() != 2 {
        return None;
    }
    let (h, m): (u64, u64) = (h.parse().ok()?, m.parse().ok()?);
    if h > 24 || m > 59 {
        return None;
    }
    let mut out = cardinal(h);
    match m {
        0 if sec.is_none() => out.push_str(" o'clock"),
        0 => out.push_str(" hundred"),
        1..=9 => out.push_str(&format!(" oh {}", cardinal(m))),
        _ => out.push_str(&format!(" {}", cardinal(m))),
    }
    if let Some(sec) = sec {
        let s: u64 = sec.parse().ok()?;
        out.push_str(&format!(" and {} seconds", cardinal(s)));
    }
    Some(out)
}

/// `2024-01-05`, and `1/5/2024` in the accent's order (American month first).
pub(crate) fn date(num: &str, accent: Accent) -> Option<String> {
    let (y, m, d) = if let [y, m, d] = num.split('-').collect::<Vec<_>>()[..]
        && y.len() == 4
    {
        (y, m, d)
    } else if let [a, b, y] = num.split('/').collect::<Vec<_>>()[..]
        && y.len() == 4
    {
        match accent {
            Accent::American => (y, a, b),
            Accent::British => (y, b, a),
        }
    } else {
        return None;
    };
    let (y, m, d): (u64, usize, u64) = (y.parse().ok()?, m.parse().ok()?, d.parse().ok()?);
    if !(1..=12).contains(&m) || !(1..=31).contains(&d) {
        return None;
    }
    Some(match accent {
        Accent::American => format!("{} {} {}", MONTHS[m - 1], ordinal(d), year(y)),
        Accent::British => format!("the {} of {} {}", ordinal(d), MONTHS[m - 1], year(y)),
    })
}

pub(crate) fn fraction(a: &str, b: &str) -> String {
    match (a, b) {
        ("1", "2") => "one half".into(),
        ("1", "4") => "one quarter".into(),
        ("3", "4") => "three quarters".into(),
        _ => match (a.parse::<u64>(), b.parse::<u64>()) {
            (Ok(n), Ok(d @ 3..=10)) => {
                let denominator = ordinal(d);
                if n == 1 {
                    format!("one {denominator}")
                } else {
                    format!("{} {}", cardinal(n), plural(&denominator))
                }
            }
            _ => format!("{} slash {}", cardinal_or_digits(a), cardinal_or_digits(b)),
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cardinals() {
        assert_eq!(cardinal(0), "zero");
        assert_eq!(cardinal(13), "thirteen");
        assert_eq!(cardinal(40), "forty");
        assert_eq!(cardinal(105), "one hundred five");
        assert_eq!(cardinal(1234), "one thousand two hundred thirty four");
        assert_eq!(cardinal(1_000_000), "one million");
        assert_eq!(
            cardinal(2_000_500_021),
            "two billion five hundred thousand twenty one"
        );
    }

    #[test]
    fn ordinals() {
        assert_eq!(ordinal(1), "first");
        assert_eq!(ordinal(2), "second");
        assert_eq!(ordinal(12), "twelfth");
        assert_eq!(ordinal(20), "twentieth");
        assert_eq!(ordinal(21), "twenty first");
        assert_eq!(ordinal(103), "one hundred third");
        assert_eq!(ordinal(1000), "one thousandth");
    }

    #[test]
    fn years() {
        assert_eq!(year(1984), "nineteen eighty four");
        assert_eq!(year(2024), "twenty twenty four");
        assert_eq!(year(2000), "two thousand");
        assert_eq!(year(2005), "two thousand five");
        assert_eq!(year(1900), "nineteen hundred");
        assert_eq!(year(1905), "nineteen oh five");
        assert_eq!(year(2010), "twenty ten");
    }

    #[test]
    fn digits_and_plurals() {
        assert_eq!(digits("007"), "zero zero seven");
        assert_eq!(plural("nineteen eighty"), "nineteen eighties");
        assert_eq!(plural("six"), "sixes");
    }
}
