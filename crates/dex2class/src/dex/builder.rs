//! Test-only: builds a small [`Dex`] by hand, interning strings, types and protos on first use.

use super::{Dex, FieldRef, MethodRef, Proto};

#[derive(Default)]
pub(crate) struct DexBuilder(pub Dex);

impl DexBuilder {
    pub fn s(&mut self, s: &str) -> u32 {
        let strings = &mut self.0.strings;
        match strings.iter().position(|x| x == s.as_bytes()) {
            Some(i) => i as u32,
            None => {
                strings.push(s.as_bytes().to_vec());
                strings.len() as u32 - 1
            }
        }
    }

    pub fn t(&mut self, desc: &str) -> u32 {
        let s = self.s(desc);
        match self.0.types.iter().position(|&x| x == s) {
            Some(i) => i as u32,
            None => {
                self.0.types.push(s);
                self.0.types.len() as u32 - 1
            }
        }
    }

    pub fn method(&mut self, class: &str, name: &str, params: &[&str], ret: &str) -> u32 {
        let p = Proto {
            shorty: self.s("V"),
            return_type: self.t(ret),
            params: params.iter().map(|p| self.t(p)).collect(),
        };
        let protos = &mut self.0.protos;
        let proto = match protos.iter().position(|x| *x == p) {
            Some(i) => i as u32,
            None => {
                protos.push(p);
                protos.len() as u32 - 1
            }
        };
        let r = MethodRef {
            class: self.t(class),
            proto,
            name: self.s(name),
        };
        self.0.methods.push(r);
        self.0.methods.len() as u32 - 1
    }

    pub fn field(&mut self, class: &str, ty: &str, name: &str) -> u32 {
        let r = FieldRef {
            class: self.t(class),
            ty: self.t(ty),
            name: self.s(name),
        };
        self.0.fields.push(r);
        self.0.fields.len() as u32 - 1
    }
}
