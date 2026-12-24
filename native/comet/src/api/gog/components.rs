use derive_getters::Getters;
use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use std::time::Duration;
use std::{fmt::Display, path::PathBuf, time::Instant};
use tokio::fs;

use reqwest::Client;

#[allow(dead_code)]
pub enum Platform {
    Windows,
    Mac,
}

impl Display for Platform {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Windows => f.write_str("windows"),
            Self::Mac => f.write_str("osx"),
        }
    }
}

#[derive(Serialize, Deserialize, Getters, Debug)]
#[serde(rename_all = "camelCase")]
struct ComponentManifest {
    application_type: String,
    #[serde(rename = "baseURI")]
    base_uri: String,
    files: Vec<ComponentFile>,
    force_update: bool,
    project_name: String,
    symlinks: Vec<ComponentSymlink>,
    timestamp: String,
    version: String,
}

#[derive(Serialize, Deserialize, Getters, Debug)]
struct ComponentFile {
    hash: String,
    path: String,
    resource: String,
    sha256: String,
    size: u32,
}

#[derive(Serialize, Deserialize, Getters, Debug)]
struct ComponentSymlink {
    path: String,
    target: String,
}

#[derive(Debug)]
pub enum Component {
    Peer,
    Overlay,
    Web,
}

#[derive(Serialize, Deserialize, Debug, Default)]
struct ComponentManifestLocal {
    pub time: i64,
    pub version: String,
}

impl Display for Component {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Peer => f.write_str("desktop-galaxy-peer"),
            Self::Overlay => f.write_str("desktop-galaxy-overlay"),
            Self::Web => f.write_str("desktop-galaxy-client"),
        }
    }
}

/// The first file of a zip archive.
fn unzip(d: &[u8]) -> Option<Vec<u8>> {
    use std::io::Read;
    let u16at = |i: usize| Some(u16::from_le_bytes(d.get(i..i + 2)?.try_into().ok()?) as usize);
    if d.get(..4)? != b"PK\x03\x04" { return None; }
    let from = d.get(30 + u16at(26)? + u16at(28)?..)?;
    // The central directory knows the sizes even when the file's own head does not.
    let end = d.windows(4).rposition(|w| w == b"PK\x05\x06")?;
    let u32at = |i: usize| Some(u32::from_le_bytes(d.get(i..i + 4)?.try_into().ok()?) as usize);
    let c = u32at(end + 16)?;
    let (packed, plain) = (u32at(c + 20)?, u32at(c + 24)?);
    let body = from.get(..packed)?;
    if u16at(8)? == 0 { return Some(body.to_vec()); }
    let mut out = Vec::with_capacity(plain);
    flate2::read::DeflateDecoder::new(body).read_to_end(&mut out).ok()?;
    (out.len() == plain).then_some(out)
}

pub async fn get_component(
    reqwest_client: &Client,
    dest_path: PathBuf,
    platform: Platform,
    component: Component,
) -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    let manifest_path = dest_path.join(format!(".{}-{}.json", component, platform));
    let local_manifest: ComponentManifestLocal = match fs::read_to_string(&manifest_path).await {
        Ok(manifest_str) => serde_json::from_str(&manifest_str).unwrap_or_default(),
        Err(err) => {
            log::debug!("Failed to read component manifest {err:?}");
            ComponentManifestLocal::default()
        }
    };
    if local_manifest.time + (24 * 3600) > chrono::Utc::now().timestamp() {
        return Ok(());
    }
    log::debug!("Checking for peer updates");
    let url = format!(
        "https://cfg.gog.com/{}/7/master/files-{}.json",
        component, platform
    );

    let manifest_res = reqwest_client.get(url).send().await?;
    let manifest: ComponentManifest = manifest_res.json().await?;

    if dest_path.exists() {
        if local_manifest.version == manifest.version && !manifest.force_update {
            return Ok(());
        }
    } else {
        fs::create_dir_all(&dest_path).await?;
    }

    let files_to_dl: Vec<&ComponentFile> = manifest
        .files()
        .iter()
        .filter(|file| !matches!(component, Component::Web) || file.path().starts_with("web"))
        .collect();

    let total_size: u32 = files_to_dl.iter().map(|file| file.size).sum();
    let mut tasks = Vec::with_capacity(files_to_dl.len());
    log::info!(
        "Downloading component {} - total download size {:.2} MiB",
        component,
        (total_size as f32) / 1024.0 / 1024.0
    );
    // Download
    for file in files_to_dl.into_iter() {
        let url = format!("{}/{}", manifest.base_uri(), file.resource());
        let reqwest_client = reqwest_client.clone();
        let file_path = dest_path.join(file.path());
        let parent = file_path.parent();
        if let Some(parent) = parent {
            fs::create_dir_all(parent).await?;
        }
        tasks.push(async move {
            let response = reqwest_client.get(url).send().await?;
            let data = response.bytes().await?;

            let plain = unzip(&data).ok_or("The archive is damaged")?;
            fs::write(&file_path, plain).await?;
            Ok::<_, Box<dyn std::error::Error + Send + Sync>>(file.size)
        });
    }

    let mut pending_tasks = futures_util::stream::iter(tasks).buffer_unordered(4);

    let mut total_dl = 0;
    let mut instant = Instant::now();
    while let Some(res) = pending_tasks.next().await {
        total_dl += res?;
        if instant.elapsed() > Duration::from_secs(1) {
            log::info!(
                "[{:?}] {:.2} / {:.2}",
                component,
                total_dl as f32 / 1024.0 / 1024.0,
                total_size as f32 / 1024.0 / 1024.0
            );
            instant = Instant::now();
        }
    }
    log::info!(
        "[{:?}] {:.2} / {:.2}",
        component,
        total_dl as f32 / 1024.0 / 1024.0,
        total_size as f32 / 1024.0 / 1024.0
    );

    #[cfg(unix)]
    for symlink in manifest.symlinks() {
        fs::symlink(symlink.target(), dest_path.join(symlink.path())).await?;
    }

    let new_manifest = ComponentManifestLocal {
        version: manifest.version().clone(),
        time: chrono::Utc::now().timestamp(),
    };
    let data = serde_json::to_string(&new_manifest).expect("Failed to serialize local manifest");
    fs::write(manifest_path, data).await?;

    Ok(())
}
