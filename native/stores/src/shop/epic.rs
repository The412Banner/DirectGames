use super::{says, Installed, Offer, Owned, Res, Shop, SignIn, Task, Vault, Wish};
use std::sync::Arc;

pub struct Epic { #[allow(dead_code)] vault: Arc<dyn Vault> }

impl Epic { pub fn new(vault: Arc<dyn Vault>) -> Self { Epic { vault } } }

impl Shop for Epic {
    fn account(&self) -> Option<String> { None }
    fn sign_in(&self) -> SignIn { SignIn::Steam }
    fn sign_out(&self) {}
    fn owned(&self) -> Res<Vec<Owned>> { Err(says("Not built yet")) }
    fn offer(&self, _: &Owned, _: Option<&str>) -> Res<Offer> { Err(says("Not built yet")) }
    fn install(&self, _: &Owned, _: &Wish, _: &dyn Task) -> Res<Installed> { Err(says("Not built yet")) }
    fn newest(&self, _: &Owned) -> Res<Option<String>> { Ok(None) }
}
