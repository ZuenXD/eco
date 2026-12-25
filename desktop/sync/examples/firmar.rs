//! Signs the Windows installer, so that Eco accepts it as an update. See CONTRIBUTING.md.
//!   cargo run -p eco-sync --example firmar -- nueva <private key file>
//!   cargo run -p eco-sync --example firmar -- <private key file> <version> <installer> <signed installer>

use eco_sync::update::{new_keys, public_text, read_key, sign, verify};
use base64::Engine;
use std::fs;
use std::io::Write;

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["nueva", file] => {
            let (private, public) = new_keys();
            // Never over an existing one: without it, the installed copies would accept no more updates.
            fs::File::create_new(file).expect("private key file").write_all(private.as_bytes()).expect("private key file");
            println!("eco.windowsKey={public}");
        }
        [key, version, installer, signed] => {
            let key = read_key(&fs::read_to_string(key).expect("private key file")).expect("private key");
            let public = public_text(&key);
            let out = sign(&fs::read(installer).expect("installer"), version, &key).expect("version");
            assert_eq!(verify(&out, &base64::engine::general_purpose::STANDARD.decode(&public).unwrap()).as_deref(), Some(version));
            fs::write(signed, out).expect("signed installer");
            println!("{signed}: {version}, {public}");
        }
        _ => panic!("nueva <private key file> | <private key file> <version> <installer> <signed installer>"),
    }
}
