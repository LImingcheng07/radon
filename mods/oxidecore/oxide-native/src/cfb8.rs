use aes::{
    Aes128, Block,
    cipher::{BlockEncrypt, KeyInit},
};
use zeroize::Zeroize;

pub struct Aes128Cfb8State {
    cipher: Aes128,
    feedback: [u8; 16],
    encrypt: bool,
}

impl Drop for Aes128Cfb8State {
    fn drop(&mut self) {
        self.feedback.zeroize();
    }
}

impl Aes128Cfb8State {
    pub fn new(key: &[u8; 16], encrypt: bool) -> Self {
        // Minecraft supplies the same bytes for the AES key and CFB IV.
        Self {
            cipher: Aes128::new(key.into()),
            feedback: *key,
            encrypt,
        }
    }

    pub fn process(&mut self, mut data: &mut [u8]) {
        if !self.encrypt {
            let mut chunks = data.chunks_exact_mut(16);
            for chunk in &mut chunks {
                // The previous register followed by these ciphertext bytes
                // contains all sixteen input blocks as sliding windows.
                let mut window = [0; 32];
                window[..16].copy_from_slice(&self.feedback);
                window[16..].copy_from_slice(chunk);
                self.feedback.copy_from_slice(chunk);
                let mut blocks: [Block; 16] =
                    std::array::from_fn(|i| Block::clone_from_slice(&window[i..i + 16]));
                self.cipher.encrypt_blocks(&mut blocks);
                for (byte, block) in chunk.iter_mut().zip(blocks) {
                    *byte ^= block[0];
                }
            }
            data = chunks.into_remainder();
        }

        // Encryption has a serial dependency on each output ciphertext byte.
        let mut register = self.feedback;
        for byte in data {
            let mut block: Block = register.into();
            self.cipher.encrypt_block(&mut block);
            let input = *byte;
            *byte ^= block[0];
            register.copy_within(1.., 0);
            register[15] = if self.encrypt { *byte } else { input };
        }
        self.feedback = register;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn nist_cfb8() {
        // SP 800-38A, F.3.7. Substitute the published IV for Minecraft's IV.
        let key = [
            0x2b, 0x7e, 0x15, 0x16, 0x28, 0xae, 0xd2, 0xa6, 0xab, 0xf7, 0x15, 0x88, 0x09, 0xcf,
            0x4f, 0x3c,
        ];
        let plain = [
            0x6b, 0xc1, 0xbe, 0xe2, 0x2e, 0x40, 0x9f, 0x96, 0xe9, 0x3d, 0x7e, 0x11, 0x73, 0x93,
            0x17, 0x2a, 0xae, 0x2d,
        ];
        let cipher = [
            0x3b, 0x79, 0x42, 0x4c, 0x9c, 0x0d, 0xd4, 0x36, 0xba, 0xce, 0x9e, 0x0e, 0xd4, 0x58,
            0x6a, 0x4f, 0x32, 0xb9,
        ];
        for encrypt in [true, false] {
            let mut state = Aes128Cfb8State::new(&key, encrypt);
            state.feedback = std::array::from_fn(|i| i as u8);
            let mut data = if encrypt { plain } else { cipher };
            state.process(&mut data);
            assert_eq!(data, if encrypt { cipher } else { plain });
        }
    }

    #[test]
    fn stream_survives_different_chunk_boundaries() {
        let key = [123; 16];
        let original: Vec<u8> = (0..4097).map(|i| i as u8).collect();
        let mut data = original.clone();
        let mut enc = Aes128Cfb8State::new(&key, true);
        let mut dec = Aes128Cfb8State::new(&key, false);
        for chunk in data.chunks_mut(39) {
            enc.process(chunk);
        }
        assert_ne!(data, original);
        for chunk in data.chunks_mut(97) {
            dec.process(chunk);
        }
        assert_eq!(data, original);
    }
}
