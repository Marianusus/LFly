//! `cargo run --example po_smoke`: a stream resolved with a PO token session, as the app does.
fn main() {
    let visitor = std::env::var("PO_VISITOR").expect("PO_VISITOR");
    let player = std::env::var("PO_PLAYER").expect("PO_PLAYER");
    let stream = std::env::var("PO_STREAM").expect("PO_STREAM");
    let core = lfly_ios::Core::new().expect("core");
    let rt = tokio::runtime::Runtime::new().unwrap();
    rt.block_on(async {
        core.set_po_session(visitor, player, stream);
        let r = core.search("Daft Punk Get Lucky".into()).await.expect("search");
        let s = r.songs.first().expect("a song").clone();
        println!("song: {} – {} ({})", s.title, s.artist, s.id);
        let st = core.stream(s).await.expect("stream");
        println!("provider: {}", st.provider);
        println!("has pot: {}", st.url.contains("pot="));
        println!("raw bytes: {}", st.url.len());
        println!("url: {}", st.url);
        println!("renewal asked: {}", core.take_po_renewal());
    });
}
