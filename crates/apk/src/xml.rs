//! Binary XML (AXML): compiled `AndroidManifest.xml` and `res/` XML files,
//! read through a cursor with `XmlPullParser` semantics.
//!
//! The file is a `RES_XML_TYPE` chunk holding a string pool, an optional
//! resource map (the attribute resource id of each leading attribute-name
//! string), and a flat sequence of node chunks: namespace start/end, element
//! start/end, and CDATA. See `ResXMLTree_*` in AOSP `ResourceTypes.h` and
//! `android.content.res.XmlBlock.Parser`.

use crate::chunk::{
    Chunk, RES_STRING_POOL_TYPE, RES_XML_CDATA_TYPE, RES_XML_END_ELEMENT_TYPE,
    RES_XML_RESOURCE_MAP_TYPE, RES_XML_START_ELEMENT_TYPE, RES_XML_TYPE, u8_at, u16_at, u32_at,
};
use crate::string_pool::{NO_STRING, PoolStr, StringPool};
use crate::value::Value;
use crate::{Error, Result};

const FIRST_NODE_TYPE: u16 = 0x0100;
const LAST_NODE_TYPE: u16 = 0x017f;
const ATTRIBUTE_MIN_SIZE: usize = 20;

/// Parser events, as `XmlPullParser` event types. Namespace nodes produce no event.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Event {
    StartDocument,
    StartTag,
    EndTag,
    Text,
    EndDocument,
}

/// The current node, decoded from its chunk.
#[derive(Clone, Copy)]
struct Node<'a> {
    line: u32,
    /// Element namespace (tags) or `NO_STRING`.
    ns: u32,
    /// Element name (tags) or text (CDATA).
    name: u32,
    attrs: &'a [u8],
    attr_size: usize,
    attr_count: usize,
    id_index: u16,
    class_index: u16,
    style_index: u16,
    text_value: Value,
}

const EMPTY_NODE: Node<'static> = Node {
    line: 0,
    ns: NO_STRING,
    name: NO_STRING,
    attrs: &[],
    attr_size: 0,
    attr_count: 0,
    id_index: 0,
    class_index: 0,
    style_index: 0,
    text_value: Value {
        data_type: 0,
        data: 0,
    },
};

/// A pull parser over AXML bytes. `next()` steps through events; accessors
/// describe the current one. Strings are borrowed from the input.
pub struct XmlParser<'a> {
    strings: StringPool<'a>,
    res_ids: &'a [u8],
    data: &'a [u8],
    next_pos: usize,
    event: Event,
    depth: u32,
    node: Node<'a>,
}

impl<'a> XmlParser<'a> {
    /// Opens an AXML document, positioned at [`Event::StartDocument`].
    pub fn new(data: &'a [u8]) -> Result<XmlParser<'a>> {
        let root = Chunk::parse(data, 0)?;
        if root.ty != RES_XML_TYPE {
            return Err(root.err("not a binary XML file"));
        }
        let mut strings = None;
        let mut res_ids: &[u8] = &[];
        let mut chunks = root.children();
        let mut first_node = root.data.len();
        loop {
            let pos = chunks.pos();
            let Some(c) = chunks.next() else { break };
            let c = c?;
            match c.ty {
                RES_STRING_POOL_TYPE if strings.is_none() => strings = Some(StringPool::parse(c)?),
                RES_XML_RESOURCE_MAP_TYPE => res_ids = &c.data[c.header_size..],
                FIRST_NODE_TYPE..=LAST_NODE_TYPE => {
                    first_node = pos;
                    break;
                }
                _ => {}
            }
        }
        Ok(XmlParser {
            strings: strings.unwrap_or(StringPool::empty()),
            res_ids,
            data: root.data,
            next_pos: first_node,
            event: Event::StartDocument,
            depth: 0,
            node: EMPTY_NODE,
        })
    }

    /// Advances to the next event. After an error the parser is at the end.
    #[expect(
        clippy::should_implement_trait,
        reason = "XmlPullParser.next(): fallible and repeats EndDocument, unlike Iterator"
    )]
    pub fn next(&mut self) -> Result<Event> {
        if self.event == Event::EndTag {
            self.depth = self.depth.saturating_sub(1);
        }
        let r = self.advance();
        if r.is_err() {
            self.next_pos = self.data.len();
            self.event = Event::EndDocument;
            self.node = EMPTY_NODE;
        }
        r
    }

    fn advance(&mut self) -> Result<Event> {
        loop {
            let Some(rest) = self.data.get(self.next_pos..).filter(|r| !r.is_empty()) else {
                self.event = Event::EndDocument;
                self.node = EMPTY_NODE;
                return Ok(Event::EndDocument);
            };
            let c = Chunk::parse(rest, self.next_pos)?;
            self.next_pos += c.data.len();
            let event = match c.ty {
                RES_XML_START_ELEMENT_TYPE => Event::StartTag,
                RES_XML_END_ELEMENT_TYPE => Event::EndTag,
                RES_XML_CDATA_TYPE => Event::Text,
                _ => continue,
            };
            self.node = parse_node(c, event)?;
            if event == Event::StartTag {
                self.depth += 1;
            }
            self.event = event;
            return Ok(event);
        }
    }

    pub fn event(&self) -> Event {
        self.event
    }

    /// Element depth: 1 inside the root element's start and end tags.
    pub fn depth(&self) -> u32 {
        self.depth
    }

    /// Source line of the current node, 0 before the first one.
    pub fn line_number(&self) -> u32 {
        self.node.line
    }

    /// The document's string pool (for callers that cache decoded strings).
    pub fn strings(&self) -> &StringPool<'a> {
        &self.strings
    }

    fn opt_string(&self, idx: u32) -> Result<Option<PoolStr<'a>>> {
        if idx == NO_STRING {
            Ok(None)
        } else {
            self.strings.get(idx).map(Some)
        }
    }

    fn is_tag(&self) -> bool {
        matches!(self.event, Event::StartTag | Event::EndTag)
    }

    /// Element name on start and end tags.
    pub fn name(&self) -> Result<Option<PoolStr<'a>>> {
        if self.is_tag() {
            self.opt_string(self.node.name)
        } else {
            Ok(None)
        }
    }

    /// Element namespace URI on start and end tags, if any.
    pub fn namespace(&self) -> Result<Option<PoolStr<'a>>> {
        if self.is_tag() {
            self.opt_string(self.node.ns)
        } else {
            Ok(None)
        }
    }

    /// Text of a [`Event::Text`] node.
    pub fn text(&self) -> Result<Option<PoolStr<'a>>> {
        if self.event == Event::Text {
            self.opt_string(self.node.name)
        } else {
            Ok(None)
        }
    }

    /// String-pool index of [`name`](Self::name), for callers that cache
    /// decoded strings by index.
    pub fn name_index(&self) -> Option<u32> {
        (self.is_tag() && self.node.name != NO_STRING).then_some(self.node.name)
    }

    /// String-pool index of [`namespace`](Self::namespace).
    pub fn namespace_index(&self) -> Option<u32> {
        (self.is_tag() && self.node.ns != NO_STRING).then_some(self.node.ns)
    }

    /// String-pool index of [`text`](Self::text).
    pub fn text_index(&self) -> Option<u32> {
        (self.event == Event::Text && self.node.name != NO_STRING).then_some(self.node.name)
    }

    /// Typed value of a [`Event::Text`] node (usually `TYPE_NULL`).
    pub fn text_value(&self) -> Option<Value> {
        (self.event == Event::Text).then_some(self.node.text_value)
    }

    /// Number of attributes on the current start tag; 0 otherwise.
    pub fn attribute_count(&self) -> usize {
        if self.event == Event::StartTag {
            self.node.attr_count
        } else {
            0
        }
    }

    /// Attribute `i` of the current start tag.
    pub fn attribute(&self, i: usize) -> Option<Attribute<'_>> {
        if i >= self.attribute_count() {
            return None;
        }
        let a = self.node.attrs.get(i * self.node.attr_size..)?;
        Some(Attribute {
            strings: &self.strings,
            res_ids: self.res_ids,
            ns: u32_at(a, 0)?,
            name: u32_at(a, 4)?,
            raw: u32_at(a, 8)?,
            value: Value {
                data_type: u8_at(a, 15)?,
                data: u32_at(a, 16)?,
            },
        })
    }

    /// Index of the attribute with namespace URI `ns` (`None`: no namespace)
    /// and local name `name`.
    pub fn find_attribute(&self, ns: Option<&str>, name: &str) -> Result<Option<usize>> {
        for i in 0..self.attribute_count() {
            let Some(a) = self.attribute(i) else { break };
            if a.name()? != name {
                continue;
            }
            let same_ns = match (a.namespace()?, ns) {
                (None, None) => true,
                (Some(have), Some(want)) => have == want,
                _ => false,
            };
            if same_ns {
                return Ok(Some(i));
            }
        }
        Ok(None)
    }

    /// Index of the attribute whose name maps to resource id `res_id`.
    pub fn find_attribute_by_id(&self, res_id: u32) -> Option<usize> {
        (0..self.attribute_count())
            .find(|&i| self.attribute(i).and_then(|a| a.resource_id()) == Some(res_id))
    }

    /// `getAttributeResourceValue`: the reference held by attribute `i`, or
    /// `default` when it is not a `TYPE_REFERENCE`.
    pub fn attribute_resource_value(&self, i: usize, default: u32) -> u32 {
        match self.attribute(i) {
            Some(a) if a.value.data_type == Value::TYPE_REFERENCE => a.value.data,
            _ => default,
        }
    }

    /// Index of the `id` attribute (`android:id`) on the current start tag.
    pub fn id_attribute(&self) -> Option<usize> {
        self.special_attribute(self.node.id_index)
    }

    /// Index of the `class` attribute on the current start tag.
    pub fn class_attribute(&self) -> Option<usize> {
        self.special_attribute(self.node.class_index)
    }

    /// Index of the `style` attribute on the current start tag.
    pub fn style_attribute(&self) -> Option<usize> {
        self.special_attribute(self.node.style_index)
    }

    /// Converts a 1-based special-attribute index (0 = none).
    fn special_attribute(&self, one_based: u16) -> Option<usize> {
        let i = (one_based as usize).checked_sub(1)?;
        (i < self.attribute_count()).then_some(i)
    }
}

fn parse_node<'a>(c: Chunk<'a>, event: Event) -> Result<Node<'a>> {
    let line = u32_at(c.header(), 8).ok_or(c.err("XML node header too small"))?;
    let ext = &c.data[c.header_size..];
    let trunc = || c.err("truncated XML node");
    let mut node = Node { line, ..EMPTY_NODE };
    match event {
        Event::StartTag => {
            node.ns = u32_at(ext, 0).ok_or_else(trunc)?;
            node.name = u32_at(ext, 4).ok_or_else(trunc)?;
            let start = u16_at(ext, 8).ok_or_else(trunc)? as usize;
            node.attr_size = u16_at(ext, 10).ok_or_else(trunc)? as usize;
            node.attr_count = u16_at(ext, 12).ok_or_else(trunc)? as usize;
            node.id_index = u16_at(ext, 14).ok_or_else(trunc)?;
            node.class_index = u16_at(ext, 16).ok_or_else(trunc)?;
            node.style_index = u16_at(ext, 18).ok_or_else(trunc)?;
            if node.attr_count > 0 && node.attr_size < ATTRIBUTE_MIN_SIZE {
                return Err(c.err("XML attribute size too small"));
            }
            node.attrs = ext
                .get(start..start + node.attr_size * node.attr_count)
                .ok_or(Error::new("XML attributes past chunk end", c.offset))?;
        }
        Event::EndTag => {
            node.ns = u32_at(ext, 0).ok_or_else(trunc)?;
            node.name = u32_at(ext, 4).ok_or_else(trunc)?;
        }
        _ => {
            node.name = u32_at(ext, 0).ok_or_else(trunc)?;
            node.text_value = Value::parse(ext, 4, c.offset + c.header_size)?;
        }
    }
    Ok(node)
}

/// One attribute of the current start tag.
#[derive(Clone, Copy)]
pub struct Attribute<'p> {
    strings: &'p StringPool<'p>,
    res_ids: &'p [u8],
    ns: u32,
    name: u32,
    raw: u32,
    /// The compiled value (`TYPE_STRING` mirrors the raw value).
    pub value: Value,
}

impl<'p> Attribute<'p> {
    /// Namespace URI, if any.
    pub fn namespace(&self) -> Result<Option<PoolStr<'p>>> {
        if self.ns == NO_STRING {
            Ok(None)
        } else {
            self.strings.get(self.ns).map(Some)
        }
    }

    /// Local name.
    pub fn name(&self) -> Result<PoolStr<'p>> {
        self.strings.get(self.name)
    }

    /// The attribute's source text, kept by aapt2 for strings and some
    /// unresolved values; `None` when only the typed value exists.
    pub fn raw_value(&self) -> Result<Option<PoolStr<'p>>> {
        if self.raw == NO_STRING {
            Ok(None)
        } else {
            self.strings.get(self.raw).map(Some)
        }
    }

    /// String-pool index of [`namespace`](Self::namespace).
    pub fn namespace_index(&self) -> Option<u32> {
        (self.ns != NO_STRING).then_some(self.ns)
    }

    /// String-pool index of [`name`](Self::name).
    pub fn name_index(&self) -> u32 {
        self.name
    }

    /// String-pool index of [`raw_value`](Self::raw_value).
    pub fn raw_value_index(&self) -> Option<u32> {
        (self.raw != NO_STRING).then_some(self.raw)
    }

    /// Attribute resource id from the resource map (e.g. `0x01010003` for
    /// `android:name`), when the name has one.
    pub fn resource_id(&self) -> Option<u32> {
        u32_at(self.res_ids, (self.name as usize).checked_mul(4)?).filter(|&id| id != 0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::string_pool::tests::build as build_pool;

    fn chunk(ty: u16, header: &[u8], body: &[u8]) -> Vec<u8> {
        let hs = 8 + header.len();
        let mut v = Vec::new();
        v.extend(ty.to_le_bytes());
        v.extend((hs as u16).to_le_bytes());
        v.extend(((hs + body.len()) as u32).to_le_bytes());
        v.extend(header);
        v.extend(body);
        v
    }

    fn words(ws: &[u32]) -> Vec<u8> {
        ws.iter().flat_map(|w| w.to_le_bytes()).collect()
    }

    fn node(ty: u16, line: u32, ext: &[u8]) -> Vec<u8> {
        chunk(ty, &words(&[line, NO_STRING]), ext)
    }

    /// `<root xmlns:a="u" a:name="x" plain="@0x7f010000">hi<child/></root>`
    fn sample() -> Vec<u8> {
        // 0 name, 1 u, 2 root, 3 x, 4 plain, 5 hi, 6 child, 7 a
        let pool = build_pool(
            &["name", "u", "root", "x", "plain", "hi", "child", "a"],
            false,
            &[],
        );
        let res_map = chunk(RES_XML_RESOURCE_MAP_TYPE, &[], &words(&[0x0101_0003]));
        let mut attrs = Vec::new();
        attrs.extend(words(&[1, 0, 3]));
        attrs.extend([8, 0, 0, Value::TYPE_STRING]);
        attrs.extend(words(&[3]));
        attrs.extend(words(&[NO_STRING, 4, NO_STRING]));
        attrs.extend([8, 0, 0, Value::TYPE_REFERENCE]);
        attrs.extend(words(&[0x7f01_0000]));
        let mut start = words(&[NO_STRING, 2]);
        // attributeStart, attributeSize, count, idIndex, classIndex, styleIndex
        start.extend([20, 0, 20, 0, 2, 0, 2, 0, 0, 0, 1, 0]);
        start.extend(attrs);
        let mut child = words(&[NO_STRING, 6]);
        child.extend([20, 0, 20, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
        let mut cdata = words(&[5]);
        cdata.extend([8, 0, 0, 0, 0, 0, 0, 0]);
        let mut body = pool;
        body.extend(res_map);
        body.extend(node(
            FIRST_NODE_TYPE, /* start namespace */
            1,
            &words(&[7, 1]),
        ));
        body.extend(node(RES_XML_START_ELEMENT_TYPE, 1, &start));
        body.extend(node(RES_XML_CDATA_TYPE, 1, &cdata));
        body.extend(node(RES_XML_START_ELEMENT_TYPE, 2, &child));
        body.extend(node(RES_XML_END_ELEMENT_TYPE, 2, &words(&[NO_STRING, 6])));
        body.extend(node(RES_XML_END_ELEMENT_TYPE, 3, &words(&[NO_STRING, 2])));
        body.extend(node(
            FIRST_NODE_TYPE + 1, /* end namespace */
            3,
            &words(&[7, 1]),
        ));
        chunk(RES_XML_TYPE, &[], &body)
    }

    #[test]
    fn pull_events_and_attributes() {
        let d = sample();
        let mut p = XmlParser::new(&d).unwrap();
        assert_eq!(p.event(), Event::StartDocument);
        assert_eq!(p.next().unwrap(), Event::StartTag);
        assert!(p.name().unwrap().unwrap() == "root");
        assert_eq!((p.depth(), p.line_number(), p.attribute_count()), (1, 1, 2));
        let a = p.attribute(0).unwrap();
        assert!(a.namespace().unwrap().unwrap() == "u");
        assert!(a.name().unwrap() == "name");
        assert!(a.raw_value().unwrap().unwrap() == "x");
        assert_eq!(a.resource_id(), Some(0x0101_0003));
        assert_eq!(
            (a.namespace_index(), a.name_index(), a.raw_value_index()),
            (Some(1), 0, Some(3))
        );
        assert_eq!(
            (p.name_index(), p.namespace_index(), p.text_index()),
            (Some(2), None, None)
        );
        let b = p.attribute(1).unwrap();
        assert!(b.namespace().unwrap().is_none());
        assert_eq!((b.namespace_index(), b.raw_value_index()), (None, None));
        assert_eq!(b.resource_id(), None);
        assert_eq!(p.find_attribute(Some("u"), "name").unwrap(), Some(0));
        assert_eq!(p.find_attribute(None, "name").unwrap(), None);
        assert_eq!(p.find_attribute(None, "plain").unwrap(), Some(1));
        assert_eq!(p.find_attribute_by_id(0x0101_0003), Some(0));
        assert_eq!(p.attribute_resource_value(1, 7), 0x7f01_0000);
        assert_eq!(p.attribute_resource_value(0, 7), 7);
        assert!(p.attribute(2).is_none());
        assert_eq!(
            (p.id_attribute(), p.class_attribute(), p.style_attribute()),
            (Some(1), None, Some(0))
        );

        assert_eq!(p.next().unwrap(), Event::Text);
        assert!(p.text().unwrap().unwrap() == "hi");
        assert_eq!((p.text_index(), p.name_index()), (Some(5), None));
        assert_eq!((p.attribute_count(), p.depth()), (0, 1));
        assert_eq!(p.next().unwrap(), Event::StartTag);
        assert_eq!(p.depth(), 2);
        assert_eq!(p.next().unwrap(), Event::EndTag);
        assert!(p.name().unwrap().unwrap() == "child");
        assert_eq!(p.depth(), 2);
        assert_eq!(p.next().unwrap(), Event::EndTag);
        assert_eq!((p.depth(), p.line_number()), (1, 3));
        assert_eq!(p.next().unwrap(), Event::EndDocument);
        assert_eq!(p.depth(), 0);
        assert_eq!(p.next().unwrap(), Event::EndDocument);
    }

    /// Walks every event and attribute, ignoring errors.
    fn walk(d: &[u8]) {
        let Ok(mut p) = XmlParser::new(d) else { return };
        for _ in 0..10_000 {
            match p.next() {
                Ok(Event::EndDocument) | Err(_) => return,
                Ok(_) => {}
            }
            let _ = (p.name(), p.namespace(), p.text());
            for i in 0..p.attribute_count() {
                let a = p.attribute(i).unwrap();
                let _ = (a.name(), a.namespace(), a.raw_value(), a.resource_id());
            }
        }
    }

    #[test]
    fn truncation_and_corruption_never_panic() {
        let d = sample();
        for n in 0..d.len() {
            walk(&d[..n]);
            // Keep the declared size so truncation hits inner chunks.
            let mut t = d[..n].to_vec();
            if n >= 8 {
                t[4..8].copy_from_slice(&(n as u32).to_le_bytes());
            }
            walk(&t);
        }
        for i in 0..d.len() {
            for x in [0x01, 0x80, 0xff] {
                let mut c = d.clone();
                c[i] ^= x;
                walk(&c);
            }
        }
    }
}
