//! `droiduin accounts`: the accounts apps keep in droiduin-system's account manager, listed
//! or removed as the system (the hub's Accounts rows under microG). Removing takes the
//! account's secrets out of the keyring too and tells apps (LOGIN_ACCOUNTS_CHANGED).

use prefix::Prefix;

use crate::{Result, broker};

pub fn run(args: &[String]) -> Result<()> {
    let prefix = Prefix::from_env()?;
    let conn = broker::open_system(&prefix)?;
    match args
        .iter()
        .map(String::as_str)
        .collect::<Vec<_>>()
        .as_slice()
    {
        [] | ["list"] => {
            for (kind, name) in system::accounts::list(&conn)? {
                println!("{kind}\t{name}");
            }
            Ok(())
        }
        ["remove", kind, name] => match system::accounts::remove(&conn, kind, name)? {
            true => Ok(()),
            false => Err(format!("no account {name} of type {kind}").into()),
        },
        _ => Err("usage: droiduin accounts [list | remove <type> <name>]".into()),
    }
}
