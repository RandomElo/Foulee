// Prevents additional console window on Windows in release, DO NOT REMOVE!!
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    // `--mcp` : serveur MCP local (lecture seule) sur stdin/stdout, sans interface.
    if std::env::args().any(|a| a == "--mcp") {
        std::process::exit(foulee_lib::lancer_mcp());
    }
    // `--importer-classements <base du téléphone>` : recopie les types de séance choisis à la main, puis quitte.
    let mut args = std::env::args().skip_while(|a| a != "--importer-classements");
    if args.next().is_some() {
        let Some(chemin) = args.next() else {
            eprintln!("il manque le chemin de la base du téléphone");
            std::process::exit(2);
        };
        std::process::exit(foulee_lib::lancer_import(std::path::Path::new(&chemin)));
    }
    foulee_lib::run()
}
