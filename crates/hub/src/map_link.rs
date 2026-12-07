//! Coordinates out of a pasted map link, for the Privacy page's custom location: Google Maps
//! (`/@lat,lon,15z`, a place's `!3dlat!4dlon`, `?q=lat,lon`, `?ll=lat,lon`), OpenStreetMap
//! (`#map=15/lat/lon`, `?mlat=lat&mlon=lon`) and `geo:lat,lon` URIs (RFC 5870). A place's own
//! coordinates win over the map view's. Nothing is fetched: a short link
//! (`maps.app.goo.gl/…`, `goo.gl/maps/…`) only redirects to a full one, so it gives
//! [`LinkError::Short`].

/// Why a link gave no coordinates.
#[derive(Debug, PartialEq)]
pub enum LinkError {
    /// A short link, which only the network could expand.
    Short,
    /// No coordinates in range in it.
    NoCoordinates,
}

/// The latitude and longitude in `link`, in range.
pub fn coordinates(link: &str) -> Result<(f64, f64), LinkError> {
    let link = link.trim();
    let lower = link.to_ascii_lowercase();
    let host = lower.split_once("://").map_or("", |(_, rest)| {
        rest.split(['/', '?', '#']).next().unwrap_or("")
    });
    if host == "maps.app.goo.gl" || (host == "goo.gl" && lower.contains("goo.gl/maps")) {
        return Err(LinkError::Short);
    }
    let decoded = percent_decode(link);
    let link = decoded.as_str();
    place(link)
        .or_else(|| pair(param(link, "mlat")?, param(link, "mlon")?))
        .or_else(|| {
            ["q", "query", "ll"]
                .iter()
                .find_map(|k| comma_pair(param(link, k)?))
        })
        .or_else(|| comma_pair(link.split_once("/@")?.1))
        .or_else(|| {
            let (_, map) = link.split_once("map=")?;
            let mut parts = map.split('/').skip(1);
            pair(parts.next()?, parts.next()?.split('&').next()?)
        })
        .or_else(|| {
            let rest = link
                .get(..4)?
                .eq_ignore_ascii_case("geo:")
                .then(|| &link[4..])?;
            comma_pair(rest.split([';', '?']).next()?)
        })
        .ok_or(LinkError::NoCoordinates)
}

/// A Google Maps place's `!3d<lat>!4d<lon>`.
fn place(link: &str) -> Option<(f64, f64)> {
    let (_, rest) = link.split_once("!3d")?;
    let (lat, rest) = rest.split_once("!4d")?;
    let lon = rest.split(['!', '?', '/', '&']).next()?;
    pair(lat, lon)
}

/// Query (or fragment) parameter `key`'s value.
fn param<'a>(link: &'a str, key: &str) -> Option<&'a str> {
    let query = link.split_once(['?', '#'])?.1;
    query.split(['&', '?', '#']).find_map(|kv| {
        let (k, v) = kv.split_once('=')?;
        (k == key).then_some(v)
    })
}

/// `lat,lon` at the start of `text` (more comma-separated parts may follow, like a zoom).
fn comma_pair(text: &str) -> Option<(f64, f64)> {
    let mut parts = text.split(',');
    pair(parts.next()?, parts.next()?)
}

fn pair(lat: &str, lon: &str) -> Option<(f64, f64)> {
    let number = |s: &str| {
        s.trim()
            .trim_end_matches(|c: char| c.is_ascii_alphabetic())
            .to_owned()
    };
    settings::parse_coordinates(&format!("{},{}", number(lat), number(lon)))
}

/// `link` with `%XX` escapes decoded and `+` as a space (as in a query).
fn percent_decode(link: &str) -> String {
    let bytes = link.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        let hex = |b: u8| (b as char).to_digit(16);
        match bytes[i] {
            b'%' if i + 2 < bytes.len() => {
                if let (Some(h), Some(l)) = (hex(bytes[i + 1]), hex(bytes[i + 2])) {
                    out.push((h * 16 + l) as u8);
                    i += 3;
                    continue;
                }
                out.push(b'%');
            }
            b'+' => out.push(b' '),
            b => out.push(b),
        }
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

#[cfg(test)]
mod tests {
    use super::*;

    const MANILA: (f64, f64) = (14.5995, 120.9842);

    #[test]
    fn reads_google_maps_links() {
        for link in [
            "https://www.google.com/maps/@14.5995,120.9842,15z",
            "https://www.google.com/maps/place/Manila/@14.6,121.0,12z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d14.5995!4d120.9842!16s",
            "https://maps.google.com/?q=14.5995,120.9842",
            "https://maps.google.com/maps?ll=14.5995,120.9842&z=15",
            "https://www.google.com/maps/search/?api=1&query=14.5995%2C120.9842",
        ] {
            assert_eq!(coordinates(link), Ok(MANILA), "{link}");
        }
    }

    #[test]
    fn reads_openstreetmap_links_and_geo_uris() {
        for link in [
            "https://www.openstreetmap.org/#map=15/14.5995/120.9842",
            "https://www.openstreetmap.org/?mlat=14.5995&mlon=120.9842#map=15/14.6/121.0",
            "geo:14.5995,120.9842",
            "GEO:14.5995,120.9842;u=35",
            "geo:14.5995,120.9842?z=15",
        ] {
            assert_eq!(coordinates(link), Ok(MANILA), "{link}");
        }
        assert_eq!(
            coordinates("https://www.google.com/maps/@-33.8688,151.2093,14z"),
            Ok((-33.8688, 151.2093))
        );
    }

    #[test]
    fn short_links_need_the_full_link() {
        assert_eq!(
            coordinates("https://maps.app.goo.gl/AbCdEf123"),
            Err(LinkError::Short)
        );
        assert_eq!(
            coordinates("https://goo.gl/maps/AbCdEf123"),
            Err(LinkError::Short)
        );
    }

    #[test]
    fn rejects_out_of_range_and_text_without_coordinates() {
        for link in [
            "https://www.google.com/maps/@94.5,120.9842,15z",
            "geo:14.5995,190.5",
            "https://www.openstreetmap.org/#map=15/-91/0",
            "https://www.google.com/maps/place/Manila",
            "Manila",
            "",
        ] {
            assert_eq!(coordinates(link), Err(LinkError::NoCoordinates), "{link}");
        }
    }
}
