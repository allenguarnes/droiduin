//! Layer calls as they cross to another process: words and file descriptors
//! (`RemoteSurface`'s `LAYERS` transaction). Everything read comes from another process:
//! what doesn't parse is refused whole.

use std::os::fd::{AsFd, BorrowedFd, OwnedFd};

use super::{Buffer, Call, Change, MAX_SIDE, Memory, PLANES, Parent, What};

const CREATE: i32 = 1;
const RELEASE: i32 = 2;
const APPLY: i32 = 3;
const WAIT: i32 = 4;
const TAKES: i32 = 5;

/// The most damage rects a change carries; more are sent as "all of it".
const MAX_DAMAGE: usize = 64;

#[derive(Default)]
struct Writer<'a> {
    words: Vec<i32>,
    fds: Vec<BorrowedFd<'a>>,
}

impl<'a> Writer<'a> {
    fn put(&mut self, words: &[i32]) {
        self.words.extend_from_slice(words);
    }

    fn long(&mut self, v: u64) {
        self.put(&[v as i32, (v >> 32) as i32]);
    }

    fn parent(&mut self, parent: Parent) {
        let (tag, id) = match parent {
            Parent::None => (0, 0),
            Parent::Host => (1, 0),
            Parent::Layer(id) => (2, id),
        };
        self.put(&[tag]);
        self.long(id);
    }

    fn change(&mut self, change: &'a Change) {
        self.long(change.layer);
        match &change.what {
            What::Parent(p) => {
                self.put(&[0]);
                self.parent(*p);
            }
            What::Buffer(None) => self.put(&[1]),
            What::Buffer(Some(b)) => {
                self.put(&[2, b.size.0, b.size.1, b.opaque as i32]);
                match &b.memory {
                    Memory::Shared(fd) => {
                        self.put(&[0]);
                        self.fds.push(fd.as_fd());
                    }
                    Memory::Dmabuf { modifier, planes } => {
                        self.put(&[planes.len() as i32]);
                        self.long(*modifier);
                        for (fd, offset, stride) in planes {
                            self.put(&[*offset as i32, *stride as i32]);
                            self.fds.push(fd.as_fd());
                        }
                    }
                }
            }
            What::Geometry {
                source,
                dest,
                transform,
            } => {
                self.put(&[3]);
                self.put(source);
                self.put(dest);
                self.put(&[*transform]);
            }
            What::Transform(t) => self.put(&[4, *t]),
            What::Crop(c) => {
                self.put(&[5]);
                self.put(c);
            }
            What::Position(x, y) => self.put(&[6, x.to_bits() as i32, y.to_bits() as i32]),
            What::Scale(x, y) => self.put(&[7, x.to_bits() as i32, y.to_bits() as i32]),
            What::Visible(v) => self.put(&[8, *v as i32]),
            What::Z(z) => self.put(&[9, *z]),
            What::Alpha(a) => self.put(&[10, a.to_bits() as i32]),
            What::Opaque(v) => self.put(&[11, *v as i32]),
            What::Damage(rects) => {
                let rects = if rects.len() > MAX_DAMAGE {
                    &[]
                } else {
                    &rects[..]
                };
                self.put(&[12, rects.len() as i32]);
                self.put(rects.as_flattened());
            }
        }
    }
}

/// `call` as words and the descriptors that go with them.
pub(super) fn encode(call: &Call) -> (Vec<i32>, Vec<BorrowedFd<'_>>) {
    let mut w = Writer::default();
    match call {
        Call::Create { id, parent } => {
            w.put(&[CREATE]);
            w.long(*id);
            w.parent(*parent);
        }
        Call::Release { id } => {
            w.put(&[RELEASE]);
            w.long(*id);
        }
        Call::Apply(changes) => {
            w.put(&[APPLY, changes.len() as i32]);
            for change in changes {
                w.change(change);
            }
        }
        Call::Wait(n) => {
            w.put(&[WAIT]);
            w.long(*n);
        }
        Call::Takes { format, modifier } => {
            w.put(&[TAKES, *format as i32]);
            w.long(*modifier);
        }
    }
    (w.words, w.fds)
}

struct Reader<'a> {
    words: &'a [i32],
    fds: std::vec::IntoIter<OwnedFd>,
}

impl Reader<'_> {
    fn array<const N: usize>(&mut self) -> Option<[i32; N]> {
        let (head, rest) = self.words.split_first_chunk::<N>()?;
        self.words = rest;
        Some(*head)
    }

    fn word(&mut self) -> Option<i32> {
        self.array::<1>().map(|[v]| v)
    }

    fn long(&mut self) -> Option<u64> {
        let [lo, hi] = self.array()?;
        Some(lo as u32 as u64 | (hi as u32 as u64) << 32)
    }

    fn float(&mut self) -> Option<f32> {
        let v = f32::from_bits(self.word()? as u32);
        v.is_finite().then_some(v)
    }

    fn parent(&mut self) -> Option<Parent> {
        let (tag, id) = (self.word()?, self.long()?);
        match tag {
            0 => Some(Parent::None),
            1 => Some(Parent::Host),
            2 => Some(Parent::Layer(id)),
            _ => None,
        }
    }

    fn buffer(&mut self) -> Option<Buffer> {
        let [w, h, opaque, planes] = self.array()?;
        if !(1..=MAX_SIDE).contains(&w) || !(1..=MAX_SIDE).contains(&h) {
            return None;
        }
        let memory = match planes as usize {
            0 => Memory::Shared(self.fds.next()?),
            n @ 1..=PLANES => {
                let modifier = self.long()?;
                let mut planes = Vec::with_capacity(n);
                for _ in 0..n {
                    let [offset, stride] = self.array()?;
                    planes.push((self.fds.next()?, offset as u32, stride as u32));
                }
                Memory::Dmabuf { modifier, planes }
            }
            _ => return None,
        };
        Some(Buffer {
            size: (w, h),
            opaque: opaque != 0,
            memory,
        })
    }

    fn change(&mut self) -> Option<Change> {
        let layer = self.long()?;
        let what = match self.word()? {
            0 => What::Parent(self.parent()?),
            1 => What::Buffer(None),
            2 => What::Buffer(Some(self.buffer()?)),
            3 => What::Geometry {
                source: self.array()?,
                dest: self.array()?,
                transform: self.word()?,
            },
            4 => What::Transform(self.word()?),
            5 => What::Crop(self.array()?),
            6 => What::Position(self.float()?, self.float()?),
            7 => What::Scale(self.float()?, self.float()?),
            8 => What::Visible(self.word()? != 0),
            9 => What::Z(self.word()?),
            10 => What::Alpha(self.float()?),
            11 => What::Opaque(self.word()? != 0),
            12 => {
                let n = usize::try_from(self.word()?).ok()?;
                if n > MAX_DAMAGE {
                    return None;
                }
                What::Damage((0..n).map(|_| self.array()).collect::<Option<_>>()?)
            }
            _ => return None,
        };
        Some(Change { layer, what })
    }
}

/// The call in `words` and `fds`; `None` if it is malformed.
pub(super) fn decode(words: &[i32], fds: Vec<OwnedFd>) -> Option<Call> {
    let mut r = Reader {
        words,
        fds: fds.into_iter(),
    };
    Some(match r.word()? {
        CREATE => Call::Create {
            id: r.long()?,
            parent: r.parent()?,
        },
        RELEASE => Call::Release { id: r.long()? },
        APPLY => {
            let n = usize::try_from(r.word()?).ok()?;
            let mut changes = Vec::new();
            for _ in 0..n {
                changes.push(r.change()?);
            }
            Call::Apply(changes)
        }
        WAIT => Call::Wait(r.long()?),
        TAKES => Call::Takes {
            format: r.word()? as u32,
            modifier: r.long()?,
        },
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fd() -> OwnedFd {
        std::fs::File::open("/dev/null").unwrap().into()
    }

    #[test]
    fn calls_survive_the_wire() {
        let change = |what| Change {
            layer: 0xfedc_ba98_7654_3210,
            what,
        };
        let calls = [
            Call::Create {
                id: u64::MAX,
                parent: Parent::Layer(7),
            },
            Call::Release { id: 3 },
            Call::Wait(1 << 40),
            Call::Takes {
                format: 0x3432_4241,
                modifier: 0x0200_0000_1234_5678,
            },
            Call::Apply(vec![
                change(What::Parent(Parent::Host)),
                change(What::Buffer(None)),
                change(What::Buffer(Some(Buffer {
                    size: (64, 32),
                    opaque: true,
                    memory: Memory::Shared(fd()),
                }))),
                change(What::Buffer(Some(Buffer {
                    size: (64, 32),
                    opaque: false,
                    memory: Memory::Dmabuf {
                        modifier: 9 << 33,
                        planes: vec![(fd(), 0, 256), (fd(), 8192, 64)],
                    },
                }))),
                change(What::Geometry {
                    source: [1, 2, 3, 4],
                    dest: [-5, 6, 7, 8],
                    transform: 4,
                }),
                change(What::Transform(3)),
                change(What::Crop([1, 2, 3, 4])),
                change(What::Position(-1.0, 2.0)),
                change(What::Scale(0.5, 2.0)),
                change(What::Visible(false)),
                change(What::Z(i32::MIN)),
                change(What::Alpha(0.25)),
                change(What::Opaque(true)),
                change(What::Damage(vec![[0, 0, 1, 1], [2, 2, 3, 3]])),
            ]),
        ];
        for call in &calls {
            let (words, fds) = encode(call);
            let owned = || {
                fds.iter()
                    .map(|f| f.try_clone_to_owned().unwrap())
                    .collect()
            };
            let back = decode(&words, owned()).unwrap();
            let (again, again_fds) = encode(&back);
            assert_eq!(words, again);
            assert_eq!(fds.len(), again_fds.len());
            // Cut anywhere, it is refused.
            for n in 0..words.len() {
                assert!(decode(&words[..n], owned()).is_none());
            }
        }
        assert!(decode(&[99], Vec::new()).is_none());
    }
}
