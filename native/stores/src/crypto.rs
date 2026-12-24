use aes::cipher::{
    block_padding::Pkcs7, BlockDecrypt, BlockDecryptMut, BlockEncrypt, BlockEncryptMut, KeyInit,
    KeyIvInit,
};
use aes::Aes256;
use rand::{rngs::OsRng, RngCore};
use zeroize::Zeroize;

pub const SESSION_KEY_LENGTH: usize = 32;
pub const AES_BLOCK_BYTES: usize = 16;
pub type SessionKey = [u8; SESSION_KEY_LENGTH];
pub type AesBlock = [u8; AES_BLOCK_BYTES];

#[derive(Clone)]
pub struct SecureSessionKey {
    pub bytes: SessionKey,
}

impl SecureSessionKey {
    pub fn new(bytes: SessionKey) -> Self {
        Self { bytes }
    }
}

impl Drop for SecureSessionKey {
    fn drop(&mut self) {
        self.bytes.zeroize();
    }
}

pub fn secure_random_bytes(out: &mut [u8]) -> bool {
    OsRng.try_fill_bytes(out).is_ok()
}

pub fn generate_session_key() -> Option<SecureSessionKey> {
    let mut bytes = [0u8; SESSION_KEY_LENGTH];
    secure_random_bytes(&mut bytes).then_some(SecureSessionKey::new(bytes))
}

pub fn crc32(data: &[u8]) -> u32 {
    crc32fast::hash(data)
}

pub fn aes256_ecb_encrypt_block(key: &SessionKey, input: &AesBlock) -> Option<AesBlock> {
    let cipher = Aes256::new_from_slice(key).ok()?;
    let mut block = (*input).into();
    cipher.encrypt_block(&mut block);
    Some(block.into())
}

pub fn aes256_ecb_decrypt_block(key: &SessionKey, input: &AesBlock) -> Option<AesBlock> {
    let cipher = Aes256::new_from_slice(key).ok()?;
    let mut block = (*input).into();
    cipher.decrypt_block(&mut block);
    Some(block.into())
}

pub fn aes256_cbc_encrypt(key: &SessionKey, iv: &AesBlock, plaintext: &[u8]) -> Option<Vec<u8>> {
    Some(
        cbc::Encryptor::<Aes256>::new(key.into(), iv.into())
            .encrypt_padded_vec_mut::<Pkcs7>(plaintext),
    )
}

pub fn aes256_cbc_decrypt(key: &SessionKey, iv: &AesBlock, ciphertext: &[u8]) -> Option<Vec<u8>> {
    if ciphertext.is_empty() || !ciphertext.len().is_multiple_of(AES_BLOCK_BYTES) {
        return None;
    }
    cbc::Decryptor::<Aes256>::new(key.into(), iv.into())
        .decrypt_padded_vec_mut::<Pkcs7>(ciphertext)
        .ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn aes_cbc_roundtrips_with_pkcs7() {
        let key = [7u8; SESSION_KEY_LENGTH];
        let iv = [3u8; AES_BLOCK_BYTES];
        let plaintext = b"steam manifest filename";
        let encrypted = aes256_cbc_encrypt(&key, &iv, plaintext).unwrap();
        assert_ne!(encrypted, plaintext);
        let decrypted = aes256_cbc_decrypt(&key, &iv, &encrypted).unwrap();
        assert_eq!(decrypted, plaintext);
    }

}
