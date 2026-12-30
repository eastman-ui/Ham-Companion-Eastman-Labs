//! Runs the HF modem library as a program, for Ham Companion's RealModemTest. The arguments are the modem's options.
//! Both ways, pieces are a kind byte, a two-byte big-endian length, and that many bytes.
//! In: R bytes from the radio, T a frequency in Hz, F the cable failed, S stop. Out: W bytes for the radio,
//! T the answer to a frequency (0 to 3, as the app's library gives it), L a log line, E stopped, with the status.

use std::io::{Read, Write};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use xara::audio::trusdx;

fn say(out: &Mutex<std::io::Stdout>, kind: u8, bytes: &[u8]) {
    let mut o = out.lock().unwrap();
    let n = bytes.len().min(65535);
    let _ = o.write_all(&[kind, (n >> 8) as u8, n as u8]);
    let _ = o.write_all(&bytes[..n]);
    let _ = o.flush();
}

fn main() {
    let modem = xara_ffi::start(std::env::args().skip(1).collect()).expect("one modem");
    let out = Arc::new(Mutex::new(std::io::stdout()));
    let done = Arc::new(AtomicBool::new(false));
    let (o, d) = (out.clone(), done.clone());
    let pump = std::thread::spawn(move || {
        loop {
            let last = d.load(Ordering::SeqCst);
            let b = trusdx::app_take(1024, Duration::from_millis(20));
            if !b.is_empty() {
                say(&o, b'W', &b);
            }
            while let Some(l) = xara_ffi::next_log() {
                say(&o, b'L', l.as_bytes());
            }
            if last && b.is_empty() {
                return;
            }
        }
    });
    let mut input = std::io::stdin().lock();
    let mut head = [0u8; 3];
    while input.read_exact(&mut head).is_ok() {
        let mut b = vec![0; usize::from(head[1]) << 8 | usize::from(head[2])];
        if input.read_exact(&mut b).is_err() {
            break;
        }
        match head[0] {
            b'R' => trusdx::app_received(&b),
            b'F' => trusdx::app_failed(&String::from_utf8_lossy(&b)),
            b'T' => {
                let hz = String::from_utf8_lossy(&b).parse().unwrap_or(0);
                let o = out.clone();
                std::thread::spawn(move || {
                    let r = match trusdx::set_freq(hz, Duration::from_secs(2)) {
                        Ok(()) => 0,
                        Err(e) if e.kind() == std::io::ErrorKind::NotConnected => 1,
                        Err(e) if e.kind() == std::io::ErrorKind::TimedOut => 2,
                        Err(_) => 3,
                    };
                    say(&o, b'T', &[r]);
                });
            }
            _ => break,
        }
    }
    let code = modem.stop();
    done.store(true, Ordering::SeqCst);
    let _ = pump.join();
    say(&out, b'E', &[code]);
}
