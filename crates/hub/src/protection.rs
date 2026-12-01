//! The notice for an app that ships a protection library (anti-tamper, anti-cheat, app
//! shielding; `prefix::protection`): its terms of service may not allow running it outside
//! a phone. On the install prompt, from `droiduin inspect`'s `protection` line, and on the
//! app's page, from what its install recorded. Apps without one show nothing.

use gpui_component::alert::Alert;

/// The notice for `products` (none: no notice); `id` is the element id.
pub fn notice(id: &'static str, products: &[String]) -> Option<Alert> {
    (!products.is_empty())
        .then(|| Alert::warning(id, text(products)).title("This app includes a protection library"))
}

fn text(products: &[String]) -> String {
    let named = match products {
        [one] => one.clone(),
        [rest @ .., last] => format!("{} and {last}", rest.join(", ")),
        [] => String::new(),
    };
    format!(
        "It ships {named}. Running it in Droiduin may not be allowed by its terms of service; \
         you are responsible for complying with them. Droiduin makes no guarantee that it \
         works or that its use is permitted."
    )
}

/// Reads `inspect`'s `protection` value: product names, comma-separated.
pub fn parse(value: &str) -> Vec<String> {
    (value.split(", "))
        .filter(|p| !p.is_empty())
        .map(str::to_owned)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_every_product_and_none_shows_nothing() {
        let products = parse("Google PairIP, NetEase Yidun, Supercell anti-tamper");
        assert_eq!(products.len(), 3);
        assert!(
            text(&products)
                .starts_with("It ships Google PairIP, NetEase Yidun and Supercell anti-tamper. ")
        );
        assert!(text(&products[..1]).starts_with("It ships Google PairIP. "));
        assert!(parse("").is_empty());
        assert!(notice("n", &[]).is_none());
    }
}
