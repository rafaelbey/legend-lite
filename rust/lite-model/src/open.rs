// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! THE MODEL'S OPEN INTERFACES (stage R, step R2, 2027-01-01; main e1ec68ff6f): the model's interfaces that are
//! neither sealed nor a record, so `records.rs` (generated) does not list their implementors and spells them
//! `crate::open::<Name>` (FrontCodegen's model mode, its rule 3 and its `MODEL_OPEN` list):
//!
//! - `com.legend.model.MappingExpansion` -- a legacy mapping's expansion, run when it is first needed ("the normalizer
//!   on demand", `docs/designs/2026-12-16-normalizer-on-demand.md`); `NormalizedModel.expansions` and `.records` hold
//!   a list of them. Its implementors are the normalizer's.
//! - `com.legend.model.FunctionBody.Generated` -- the non-sealed arm of the sealed `FunctionBody`: the body of a
//!   function lite writes itself, which the type-checker writes where it compiles the function
//!   (`compiler.spec.BodyWriter`).
//!
//! NOT REPLAYED YET (stage R, R3) -- A TEMPORARY, and a loud one: each is an UNINHABITED type here. No value of
//! either can be built, so no Rust code can hold an expansion or a generated body it does not have: the two lists of
//! a `NormalizedModel` are empty (what main's three-component constructor gives, `NormalizedModel.java:56-59`, and
//! what every model was at the pin), a `FunctionBody` is `Statements`, and a `match` over either is exhaustive
//! without an arm. The replay gives each its shape (the normalizer's expansions are behaviour a crate ABOVE this one
//! supplies: a trait object, or the layer's own enum) and drops nothing else: the generated file already holds the
//! slots.
//!
//! The record codec (`RecordCodec`) has no rule for an implementor that is not a record and throws; a value of
//! either type here would have to say the same, and there is none to say it.
//!
//! STILL SO AFTER THE MODEL'S REPLAY (stage R, R3, 2027-01-02): this crate follows every record of main's at
//! e1ec68ff6f and its door answers as main's does, and no answer of the door holds either type (main's door builds
//! `FunctionBody.Statements` alone and no `NormalizedModel`). What implements them is above this crate and not
//! replayed: the normalizer on demand (`normalizer.MappingNormalizer.LegacyExpansion`) and the type-checker's
//! `compiler.spec.BodyWriter`. The shape for the crate that replays them: each a trait this module declares with the
//! interface's methods, held as `Arc<dyn _>` and equal by identity (neither implementor is a record), written by the
//! codec through the implementor's named form (`RecordCodec.FORMS`: `mappingFqn`, `mappedClasses`,
//! `substitutedStores` for an expansion); `MappingExpansion`'s nested records (`Expanded`, `Refusal`, `Program`,
//! `Derived`, `PropertyTyping`) are not generated today -- the generator's walk does not enter an open interface --
//! and `Refusal` holds a `RuntimeException`, which is a `JavaError` here and has no codec form (`RecordCodec` refuses
//! one).

use lite_front::codec::{Codec, Writer};

/// `com.legend.model.MappingExpansion`: not replayed yet (stage R, R3); uninhabited until it is.
#[derive(Clone, Debug, PartialEq)]
pub enum MappingExpansion {}

/// `com.legend.model.FunctionBody.Generated`: not replayed yet (stage R, R3); uninhabited until it is.
#[derive(Clone, Debug, PartialEq)]
pub enum FunctionBodyGenerated {}

impl Codec for MappingExpansion {
    fn write(&self, _w: &mut Writer, _exact: bool) {
        match *self {}
    }
}

impl Codec for FunctionBodyGenerated {
    fn write(&self, _w: &mut Writer, _exact: bool) {
        match *self {}
    }
}
