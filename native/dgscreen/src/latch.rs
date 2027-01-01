//! When a game's picture goes to Android.
//!
//! Android takes one picture per refresh. A game that makes several in that time got its first one sent as soon
//! as the one before was taken, and there it lay for most of a refresh while newer ones came. Such a game's newest
//! picture is now sent shortly before Android takes the next. All other games send theirs at once, as before.
//! The idea is Bannerlator's (its compositor's latch.rs); the moment is measured here from when Android took the last ones.

/// How long before it a picture is sent, to begin with.
const LEAD: u64 = 2_500_000;
/// What is handed over less than this before the moment goes with the next one. Android's word that it has taken a
/// picture can come a little before that moment as it is reckoned here.
const CLOSE: u64 = 1_000_000;
/// Of the last 32 hand-overs, for how many a newer picture had replaced an older one: from a quarter on the game counts
/// as faster than the display (90 pictures a second on 60 Hz are a half), below an eighth no more.
const ENTER: u32 = 8;
const LEAVE: u32 = 4;

#[derive(Default)]
pub struct Latch {
    /// When Android last took a picture, by its own word.
    taken: u64,
    /// Pictures the game has finished since the last one was handed over.
    came: u32,
    /// One bit for each of those.
    history: u32,
    fast: bool,
    lead: u64,
    calm: u32,
    /// For the log: handed over at the last moment, and too late for it.
    pub held: u32,
    pub missed: u32,
}

impl Latch {
    /// More pictures than the display can show.
    pub fn fast(&self) -> bool { self.fast }
    pub fn lead(&self) -> u64 { self.lead.max(LEAD) }

    pub fn came(&mut self) { self.came += 1; }

    /// When Android takes the next picture one could still be in time for.
    fn next(&self, now: u64, beat: u64) -> u64 { self.taken + ((now + CLOSE).saturating_sub(self.taken) / beat + 1) * beat }

    /// When the picture that could go now should go: None = now. `beat` is the time between two pictures of the display.
    pub fn wait(&self, now: u64, beat: u64) -> Option<u64> {
        // Nothing to go by, or no time worth waiting for.
        if !self.fast() || self.taken == 0 || beat < 2 * self.lead() || now.saturating_sub(self.taken) > 20 * beat { return None; }
        let at = self.next(now, beat) - self.lead();
        (at > now).then_some(at)
    }

    /// A picture is handed over. Returns the moment it is meant for, 0 = none in particular.
    pub fn handed(&mut self, now: u64, beat: u64) -> u64 {
        let n = std::mem::take(&mut self.came);
        self.history = self.history << 1 | (n >= 2) as u32;
        let often = self.history.count_ones();
        self.fast = often >= if self.fast { LEAVE } else { ENTER };
        if !self.fast() || self.taken == 0 || now <= self.taken || beat == 0 { return 0; }
        self.held += 1;
        self.next(now, beat)
    }

    /// Android says when it took a picture, and that was meant for `aimed`.
    pub fn taken(&mut self, at: u64, aimed: u64, beat: u64) {
        self.taken = at;
        if aimed == 0 { return; }
        if at > aimed + beat / 2 {
            // A refresh later than meant: earlier from now on, but never so early that nothing is won.
            self.missed += 1;
            self.calm = 0;
            self.lead = (self.lead() + 500_000).min(beat / 2);
        } else {
            self.calm += 1;
            if self.calm > 1000 { self.calm = 0; self.lead = self.lead().saturating_sub(250_000).max(LEAD); }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const B: u64 = 8_333_333;

    /// `each` pictures a refresh for `n` refreshes; Android takes one at every whole beat.
    fn run(l: &mut Latch, from: u64, n: u64, each: u32) {
        for i in from..from + n {
            for _ in 0..each { l.came(); }
            let now = i * B + 1_000_000;
            let aimed = l.handed(l.wait(now, B).unwrap_or(now), B);
            l.taken((i + 1) * B, aimed, B);
        }
    }

    #[test]
    fn a_game_within_the_display_sends_at_once() {
        let mut l = Latch::default();
        run(&mut l, 1, 50, 1);
        assert!(!l.fast() && l.wait(51 * B + 1_000_000, B).is_none());
        // 130 pictures a second on 120 Hz: now and then two in one refresh.
        for i in 0..20 { run(&mut l, 51 + i * 6, 5, 1); run(&mut l, 56 + i * 6, 1, 2); assert!(!l.fast()); }
        assert_eq!((l.held, l.missed), (0, 0));
    }

    #[test]
    fn ninety_on_sixty_counts_as_faster() {
        let mut l = Latch::default();
        for i in 0..20 { run(&mut l, 1 + i * 2, 1, 1); run(&mut l, 2 + i * 2, 1, 2); }
        assert!(l.fast() && l.missed == 0);
        // With nothing newer until the moment comes the picture that waits still goes in time.
        assert_eq!(l.wait(41 * B + 2_000_000, B), Some(42 * B - LEAD));
    }

    #[test]
    fn a_fast_game_sends_its_newest_just_before_the_next_is_taken() {
        let mut l = Latch::default();
        run(&mut l, 1, 10, 3);
        assert!(l.fast());
        assert_eq!(l.wait(11 * B + 1_000_000, B), Some(12 * B - LEAD));
        // The moment has come, or has just passed: now.
        assert_eq!(l.wait(12 * B - LEAD, B), None);
        assert_eq!(l.wait(12 * B - CLOSE - 1, B), None);
        // Just before it, as when Android's word comes early: the next one is meant.
        assert_eq!(l.wait(12 * B - 50_000, B), Some(13 * B - LEAD));
        assert_eq!(l.missed, 0);
    }

    #[test]
    fn too_late_makes_it_earlier_up_to_half_a_refresh() {
        let mut l = Latch::default();
        run(&mut l, 1, 10, 3);
        let before = l.lead();
        for _ in 0..3 { l.came(); }
        let aimed = l.handed(12 * B - LEAD, B);
        assert_eq!(aimed, 12 * B);
        l.taken(13 * B, aimed, B);
        assert!(l.missed == 1 && l.lead() > before);
        for i in 13..60 { for _ in 0..3 { l.came(); } let a = l.handed((i + 1) * B - l.lead(), B); l.taken((i + 2) * B, a, B); }
        assert!(l.lead() <= B / 2);
    }

    #[test]
    fn slowing_down_ends_it_and_so_does_a_long_silence() {
        let mut l = Latch::default();
        run(&mut l, 1, 10, 3);
        assert!(l.wait(100 * B, B).is_none(), "nothing heard for long");
        run(&mut l, 11, 40, 1);
        assert!(!l.fast());
    }

    #[test]
    fn a_very_fast_display_leaves_nothing_to_win() {
        let mut l = Latch::default();
        for _ in 0..10 { for _ in 0..3 { l.came(); } let a = l.handed(1_000_000, 4_000_000); l.taken(4_000_000, a, 4_000_000); }
        assert!(l.wait(5_000_000, 4_000_000).is_none());
    }
}
