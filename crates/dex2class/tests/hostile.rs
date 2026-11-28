//! A hostile dex must fail the classes it breaks, never panic the translator, which runs on
//! the host at install: instruction operands naming entries past the dex's tables (found by
//! fuzzing mutated fixtures).

use dex2class::{
    dex::{Dex, insn_units},
    translate::{App, NoClassInfo, Translator},
};

/// Translates every class of `dex`; returns how many failed.
fn failures(dex: Dex) -> usize {
    let dexes = [dex];
    let app = App::new(&dexes, &NoClassInfo);
    let t = Translator::new(&app, 0);
    (0..dexes[0].classes.len())
        .filter(|&i| t.translate_class(i).is_err())
        .count()
}

/// The fixture with every operand of instructions with opcode `op` (whose second code unit
/// is a pool index) set to `index`; how many it changed.
fn with_index(op: u8, index: u16) -> (Dex, usize) {
    let bytes = include_bytes!("fixtures/basic.dex");
    let mut dex = Dex::parse(bytes).unwrap();
    let mut changed = 0;
    for def in &mut dex.classes {
        for m in def
            .direct_methods
            .iter_mut()
            .chain(&mut def.virtual_methods)
        {
            let Some(code) = &mut m.code else { continue };
            let mut at = Vec::new();
            let mut pc = 0;
            for u in insn_units(&code.insns) {
                if u[0] & 0xff == op as u16 {
                    at.push(pc + 1);
                }
                pc += u.len();
            }
            for i in at {
                code.insns[i] = index;
                changed += 1;
            }
        }
    }
    (dex, changed)
}

#[test]
fn operands_past_the_tables_do_not_panic() {
    // const-string, const-class, new-instance, sget, invoke-virtual, invoke-direct,
    // invoke-static. A method that can't be translated fails, or throws where it runs
    // (soft verification); a panic fails the test.
    let mut tried = 0;
    for op in [0x1a, 0x1c, 0x22, 0x60, 0x6e, 0x70, 0x71] {
        let (dex, changed) = with_index(op, 0xfff0);
        tried += changed;
        failures(dex);
    }
    assert!(tried > 0);
}

/// A parameter type whose descriptor is mangled (`va/lang/Integer;`) fails its method: the
/// fixture as fuzzing changed it (byte offset, new value).
#[test]
fn parameters_of_no_type_do_not_panic() {
    let mut bytes = include_bytes!("fixtures/lambda.dex").to_vec();
    for (at, value) in [
        (1088, 0),
        (1089, 0),
        (1090, 141),
        (1091, 7),
        (1610, 102),
        (1646, 255),
        (1647, 255),
        (1648, 255),
        (1649, 255),
    ] {
        bytes[at] = value;
    }
    failures(Dex::parse(&bytes).unwrap());
}
