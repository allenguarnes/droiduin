//! English text to Kokoro phoneme chunks: normalization, G2P, then chunking. A chunk is one
//! sentence (or, for long sentences, clauses or word runs) within the model's 510-token
//! context; the first chunk is kept short so speech starts quickly. Each chunk remembers
//! where its words start, in phoneme tokens and in the source text, for range events.

mod g2p;
mod lexicon;
mod lts;
mod normalize;
mod numbers;

use std::ops::Range;

pub(crate) use g2p::G2p;
use g2p::Next;
pub(crate) use lexicon::{Accent, Lexicon};
use normalize::{Kind, normalize};

/// The model's context is 512 tokens, two of which are the boundary pads.
pub(crate) const MAX_TOKENS: usize = 510;
/// The first chunk splits at a clause boundary past this many tokens, for latency.
const FIRST_CHUNK_TOKENS: usize = 100;
/// Silence after a paragraph break, on top of the model's own sentence-final pause.
const PARAGRAPH_PAUSE_MS: u32 = 300;

/// Where a word starts.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct WordMark {
    /// Byte range in the source text.
    pub(crate) span: Range<usize>,
    /// Offset in the chunk's phonemes, in characters (= tokens).
    pub(crate) at: usize,
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Chunk {
    pub(crate) phonemes: String,
    pub(crate) words: Vec<WordMark>,
    /// Silence to add after the chunk's audio.
    pub(crate) pause_ms: u32,
}

enum Item {
    Word { ps: String, span: Range<usize> },
    Punct(char),
}

fn sentence_end(c: char) -> bool {
    matches!(c, '.' | '!' | '?' | '…')
}

fn clause_end(c: char) -> bool {
    matches!(c, ',' | ';' | ':' | '—')
}

/// Splits `text` into chunks to synthesize, in order.
pub(crate) fn chunks(text: &str, g2p: &G2p) -> Vec<Chunk> {
    let tokens = normalize(text, g2p.accent());
    // Phonemes right to left, so each word knows what follows it.
    let mut items: Vec<Item> = Vec::with_capacity(tokens.len());
    let mut next = Next::End;
    for t in tokens.iter().rev() {
        match &t.kind {
            Kind::Word(w) => {
                let ps = g2p.word(w, next);
                next = Next::of(&ps);
                items.push(Item::Word {
                    ps,
                    span: t.span.clone(),
                });
            }
            Kind::Punct(c) => {
                next = Next::End;
                items.push(Item::Punct(*c));
            }
            Kind::Break => {
                next = Next::End;
                items.push(Item::Punct('\n'));
            }
        }
    }
    items.reverse();
    let mut out = Vec::new();
    let mut sentence: Vec<Item> = Vec::new();
    let mut items = items.into_iter().peekable();
    while let Some(item) = items.next() {
        let ends = match &item {
            Item::Punct('\n') => {
                flush_sentence(&mut sentence, &mut out);
                if let Some(last) = out.last_mut() {
                    last.pause_ms = PARAGRAPH_PAUSE_MS;
                }
                continue;
            }
            Item::Punct(c) => sentence_end(*c),
            Item::Word { .. } => false,
        };
        sentence.push(item);
        if ends {
            // Closing quotes and brackets belong to the sentence they close.
            while let Some(Item::Punct(c)) = items.peek()
                && (sentence_end(*c) || matches!(c, '”' | ')'))
            {
                sentence.extend(items.next());
            }
            flush_sentence(&mut sentence, &mut out);
        }
    }
    flush_sentence(&mut sentence, &mut out);
    out
}

/// Renders one sentence into chunks within the limits.
fn flush_sentence(sentence: &mut Vec<Item>, out: &mut Vec<Chunk>) {
    if !sentence.iter().any(|i| matches!(i, Item::Word { .. })) {
        sentence.clear();
        return;
    }
    let limit = if out.is_empty() {
        FIRST_CHUNK_TOKENS
    } else {
        MAX_TOKENS
    };
    let whole = render(sentence);
    if whole.phonemes.chars().count() <= limit {
        out.push(whole);
        sentence.clear();
        return;
    }
    // Clauses, packed greedily up to the limit; a clause over the hard limit splits at words.
    let mut clauses: Vec<Vec<Item>> = vec![Vec::new()];
    for item in sentence.drain(..) {
        let ends = matches!(item, Item::Punct(c) if clause_end(c));
        clauses.last_mut().unwrap().push(item);
        if ends {
            clauses.push(Vec::new());
        }
    }
    let mut current: Vec<Item> = Vec::new();
    let mut first = out.is_empty();
    for clause in clauses.into_iter().filter(|c| !c.is_empty()) {
        let limit = if first {
            FIRST_CHUNK_TOKENS
        } else {
            MAX_TOKENS
        };
        let mut candidate = std::mem::take(&mut current);
        let before = candidate.len();
        candidate.extend(clause);
        if tokens(&candidate) <= limit || before == 0 && tokens(&candidate) <= MAX_TOKENS {
            current = candidate;
            continue;
        }
        let clause = candidate.split_off(before);
        if !candidate.is_empty() {
            out.push(render(&candidate));
            first = false;
        }
        if tokens(&clause) <= MAX_TOKENS {
            current = clause;
        } else {
            split_words(clause, out);
            first = false;
        }
    }
    if !current.is_empty() {
        out.push(render(&current));
    }
}

/// A clause too long for the model: runs of words up to the limit. A single word over the
/// limit is cut (it can't be spoken whole).
fn split_words(clause: Vec<Item>, out: &mut Vec<Chunk>) {
    let mut run: Vec<Item> = Vec::new();
    for mut item in clause {
        if let Item::Word { ps, .. } = &mut item
            && let Some((cut, _)) = ps.char_indices().nth(MAX_TOKENS)
        {
            ps.truncate(cut);
        }
        run.push(item);
        if tokens(&run) > MAX_TOKENS {
            let last = run.pop();
            if !run.is_empty() {
                out.push(render(&run));
            }
            run.clear();
            run.extend(last);
        }
    }
    if !run.is_empty() {
        out.push(render(&run));
    }
}

fn tokens(items: &[Item]) -> usize {
    render(items).phonemes.chars().count()
}

/// Joins words with spaces; punctuation attaches to the word before it, opening marks to
/// the word after.
fn render(items: &[Item]) -> Chunk {
    let mut phonemes = String::new();
    let mut words = Vec::new();
    let mut open = false;
    for item in items {
        match item {
            Item::Word { ps, span } => {
                if !phonemes.is_empty() && !open {
                    phonemes.push(' ');
                }
                open = false;
                words.push(WordMark {
                    span: span.clone(),
                    at: phonemes.chars().count(),
                });
                phonemes.push_str(ps);
            }
            Item::Punct(c @ ('(' | '“')) => {
                if !phonemes.is_empty() && !open {
                    phonemes.push(' ');
                }
                phonemes.push(*c);
                open = true;
            }
            Item::Punct('\n') => {}
            Item::Punct(c) => phonemes.push(*c),
        }
    }
    Chunk {
        phonemes,
        words,
        pause_ms: 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g2p() -> G2p {
        G2p::new(
            std::sync::Arc::new(Lexicon::parse(g2p::tests::DICT)),
            Accent::American,
        )
    }

    fn phonemes(text: &str) -> Vec<String> {
        chunks(text, &g2p())
            .into_iter()
            .map(|c| c.phonemes)
            .collect()
    }

    #[test]
    fn sentences_become_chunks() {
        assert_eq!(
            phonemes("Hello, world! The apple is red. “Go to it.”"),
            ["həlˈO, wˈɜɹld!", "ði ˈæpᵊl ɪz ɹˈɛd.", "“ɡˈO tʊ ˈɪt.”"]
        );
    }

    #[test]
    fn words_map_back_to_the_source() {
        let text = "Hello, world!";
        let c = &chunks(text, &g2p())[0];
        let marks: Vec<(&str, usize)> = c
            .words
            .iter()
            .map(|w| (&text[w.span.clone()], w.at))
            .collect();
        assert_eq!(marks, [("Hello", 0), ("world", 7)]);
        assert_eq!(c.phonemes.chars().nth(7), Some('w'));
    }

    #[test]
    fn paragraphs_add_a_pause() {
        let c = chunks("Hello\n\nworld", &g2p());
        assert_eq!(c.len(), 2);
        assert_eq!((c[0].pause_ms, c[1].pause_ms), (PARAGRAPH_PAUSE_MS, 0));
    }

    #[test]
    fn long_sentences_split_at_clauses_then_words() {
        let clause = "hello world hello world hello world hello world hello world";
        // A short first sentence, then a long one.
        let text = format!("Go. {}.", [clause; 12].join(", "));
        let c = chunks(&text, &g2p());
        assert_eq!(c[0].phonemes, "ɡˈO.");
        assert!(c.len() > 2);
        for chunk in &c[1..] {
            let n = chunk.phonemes.chars().count();
            assert!(n <= MAX_TOKENS, "{n}");
        }
        // Clause boundaries: every chunk but the last ends in a comma.
        for chunk in &c[1..c.len() - 1] {
            assert!(chunk.phonemes.ends_with(','), "{}", chunk.phonemes);
        }
        // One clause over the limit splits between words.
        let long = ["hello"; 120].join(" ");
        let c = chunks(&format!("Go. {long}"), &g2p());
        assert!(c.len() >= 3);
        assert!(c.iter().all(|c| c.phonemes.chars().count() <= MAX_TOKENS));
        let words: usize = c.iter().map(|c| c.words.len()).sum();
        assert_eq!(words, 121);
    }

    #[test]
    fn the_first_chunk_stays_short() {
        let clause = "hello world hello world hello world";
        let text = format!("{}.", [clause; 6].join(", "));
        let c = chunks(&text, &g2p());
        assert!(c[0].phonemes.chars().count() <= FIRST_CHUNK_TOKENS);
        assert!(c[0].phonemes.ends_with(','));
        assert!(c.len() >= 2);
    }

    /// Golden phonemes with the real dictionary, opt-in: needs the component installed under
    /// `target/kokoro-prefix` (run `cargo run --release -p speech --example kokoro_say`).
    #[test]
    #[ignore]
    fn golden_sentences_with_cmudict() {
        let root =
            std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/kokoro-prefix");
        let dir = crate::engine::kokoro::component::component(&root)
            .current_dir()
            .expect("install the component first");
        let dict = std::fs::read_to_string(dir.join("cmudict.dict")).unwrap();
        let lexicon = std::sync::Arc::new(Lexicon::parse(&dict));
        let us = G2p::new(lexicon.clone(), Accent::American);
        let gb = G2p::new(lexicon, Accent::British);
        let say = |text: &str, g2p: &G2p| -> Vec<String> {
            chunks(text, g2p).into_iter().map(|c| c.phonemes).collect()
        };
        assert_eq!(
            say(
                "I read the book yesterday; I'll read another tomorrow.",
                &us
            ),
            ["ˌI ɹˈid ðə bˈʊk jˈɛstəɹdˌA; ˈIl ɹˈid ənˈʌðəɹ təmˈɑɹˌO."]
        );
        assert_eq!(
            say(
                "I read the book yesterday; I'll read another tomorrow.",
                &gb
            ),
            ["ˌI ɹˈiːd ðə bˈʊk jˈɛstədˌA; ˈIl ɹˈiːd ənˈʌðə təmˈɑːɹˌQ."]
        );
        assert_eq!(
            say("Dr. Smith paid $1,234.56 on Jan. 5, 2024.", &us),
            [
                "dˈɑktəɹ smˈɪθ pˈAd wˈʌn θˈWzənd tˈu hˈʌndɹəd θˈɜɹdˌi fˈɔɹ dˈɑləɹz ənd fˈɪfti sˈɪks sˈɛnts ˌɑn ʤˈænjuˌɛɹi fˈɪfθ,",
                "twˈɛnti twˈɛnti fˈɔɹ."
            ]
        );
        assert_eq!(
            say("Water, butter and little bottles.", &us),
            ["wˈɔɾəɹ, bˈʌɾəɹ ənd lˈɪɾᵊl bˈɑɾəlz."]
        );
        assert_eq!(
            say("Water, butter and little bottles.", &gb),
            ["wˈɔːtə, bˈʌtə ənd lˈɪtᵊl bˈɒtəlz."]
        );
        assert_eq!(
            say("Visit www.example.com at 3:30 pm. Then rest.", &us),
            [
                "vˈɪzət dˈʌbəlju dˈʌbəlju dˈʌbəlju dˈɑt ɪɡzˈæmpᵊl dˈɑt kˈɑm æt θɹˈi θˈɜɹdˌi pˈi ˈɛm.",
                "ðˈɛn ɹˈɛst."
            ]
        );
        assert_eq!(
            say("The apple, an hour, a cat.", &us),
            ["ði ˈæpᵊl, ɐn ˈWəɹ, ɐ kˈæt."]
        );
    }
}
