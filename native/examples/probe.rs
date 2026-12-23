// SPDX-License-Identifier: GPL-3.0-or-later
//! Prints what the gyro reader finds in clips, on a computer: cargo run --release --example probe -- clip.mp4 ...
use skygrade_stab::{ describe, load };

fn main() {
    for path in std::env::args().skip(1) {
        let mut file = std::fs::File::open(&path).unwrap();
        let size = file.metadata().unwrap().len();
        match load(&mut file, size, &path) {
            Ok(stab) => println!("{path}: {}", describe(&stab, 3)),
            Err(e) => println!("{path}: NO GYRO: {e}"),
        }
    }
}
