// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The protocol records' own methods that name resolution calls (2026-11-12, phase 3's names slice,
//! docs/rust-port/PHASE3.md): ported here, beside the records, because Java has them on the records
//! (`com.legend.protocol`'s `TypeExpression.rawClassName`, `Protocol.PStereotype.withProfile` and
//! `PTaggedValue.withProfile`, `KeyExpression.withValue`, `AppliedFunction.withParameters`, `PathLiteral`'s
//! `withChildren`, `GraphFetchLiteral.arguments`, `withArguments` and `withClassNames`). Each copies every component
//! it does not replace, as Java's does.
//!
//! And the registry of the island languages (`com.legend.protocol.spec.IslandLanguage`, main's `e3aaf7f4b` and
//! `1082285b5`, replayed 2026-11-23 at the merge of main at `4dfbb5b76`, ruling 46): each language's opener, its text's
//! key on the wire, whether it takes a profile and whether the engine's dialect refuses it -- the facts the parser and
//! the emitter read, so that neither names a language.

use std::sync::Arc;

use crate::jcat;
use crate::jtypes::JStr;
use crate::records::{
    AppliedFunction, GraphFetchLiteral, GraphFetchLiteralNode, GraphFetchLiteralSubTypeNode, IslandLanguage,
    KeyExpression, LambdaFunction, PStereotype, PTag, PTaggedValue, PathLiteral, TypeExpression, ValueSpecification,
};
use crate::ustr::{eq, starts_with};

impl TypeExpression {
    /// `TypeExpression.rawClassName(t)`: a name's or a generic's head, `None` for any other form (never a refusal:
    /// `TypeClassifier.headFqn` is the reading that refuses).
    pub fn raw_class_name(&self) -> Option<&JStr> {
        match self {
            TypeExpression::TypeExpressionNameRef(n) => Some(&n.name),
            TypeExpression::TypeExpressionGeneric(g) => Some(&g.name),
            _ => None,
        }
    }
}

impl IslandLanguage {
    /// `values()`: every language, in declaration order.
    pub const VALUES: [IslandLanguage; 4] = [
        IslandLanguage::SQL,
        IslandLanguage::IQ,
        IslandLanguage::CYPHER,
        IslandLanguage::TS,
    ];

    /// The constant's constructor arguments: its opener, its text's key, whether it takes a profile, whether it is a
    /// lite extension.
    fn facts(self) -> (&'static str, &'static str, bool, bool) {
        match self {
            // `#SQL{ select ... }#`: Postgres SQL, upstream's sql-expression extension
            IslandLanguage::SQL => ("SQL", "sql", false, false),
            // `#IQ{ select ... }#` and `#IQ:<profile>{ select ... }#`: lite's SAP IQ island, a profile one of a closed set
            IslandLanguage::IQ => ("IQ", "sql", true, true),
            // `#Cypher{ MATCH ... }#`: lite's Cypher island, its wire value `{"cypher": <text>}`
            IslandLanguage::CYPHER => ("Cypher", "cypher", false, true),
            // `#TS{ ... }#`: lite's timeseries language, its wire value `{"ts": <text>}`
            IslandLanguage::TS => ("TS", "ts", false, true),
        }
    }

    /// `opener()`: the name between `#` and the profile or the brace, as written (`IQ` of `#IQ:iq16-odbc{`); the
    /// wire's `classInstance` type.
    pub fn opener(self) -> &'static str {
        self.facts().0
    }

    /// `textKey()`: the key of the island's text in its wire value (`sql`, `cypher`, `ts`).
    pub fn text_key(self) -> &'static str {
        self.facts().1
    }

    /// `profiled()`: whether the island may name a profile, `#IQ:<profile>{`.
    pub fn profiled(self) -> bool {
        self.facts().2
    }

    /// `liteExtension()`: whether the language is lite's own, which the engine's dialect refuses as an unknown island
    /// type.
    pub fn lite_extension(self) -> bool {
        self.facts().3
    }

    /// `named(discriminator)`: the language an island's discriminator (`SQL`, `IQ`, `IQ:iq16-odbc`) names, or `None`
    /// when it names none of these (a graph-fetch tree, a table reference, another island).
    pub fn named(discriminator: &[u16]) -> Option<IslandLanguage> {
        IslandLanguage::VALUES
            .into_iter()
            .find(|l| eq(discriminator, l.opener()) || l.profiled() && opens_a_profile(discriminator, l.opener()))
    }

    /// `profileOf(discriminator)`: the profile `discriminator` names after its language's opener and a colon; `None`
    /// when it names none.
    pub fn profile_of(self, discriminator: &[u16]) -> Option<&[u16]> {
        let opener = self.opener();
        (self.profiled() && opens_a_profile(discriminator, opener)).then(|| &discriminator[opener.len() + 1..])
    }

    /// `unknownProfile(profile)`: why `profile` is not one of this language's profiles, or `None` when it is (the IQ
    /// island's closed set, `IqProfile`).
    pub fn unknown_profile(self, profile: &[u16]) -> Option<JStr> {
        if self != IslandLanguage::IQ {
            return Some(jcat!("the ", self.opener(), " island takes no profile"));
        }
        if IQ_PROFILES.iter().any(|name| eq(profile, name)) {
            None
        } else {
            // `IqProfile.unknown(name)`
            Some(jcat!(
                "unknown #IQ{...}# profile '",
                profile,
                "': a profile is one of ",
                IQ_PROFILES.join(", ")
            ))
        }
    }
}

/// `IqProfile`'s spellings, in declaration order.
const IQ_PROFILES: &[&str] = &[
    "iq16-default",
    "iq16-odbc",
    "iq16-tds",
    "sqla17-default",
    "sqla17-tds",
    "iq17-default",
    "iq17-odbc",
    "iq17-tds",
];

impl PStereotype {
    /// `withProfile(resolved)`: this stereotype with its profile replaced (the same value when it is unchanged).
    pub fn with_profile(&self, resolved: &JStr) -> PStereotype {
        PStereotype {
            profile: resolved.clone(),
            value: self.value.clone(),
            profile_source_information: self.profile_source_information.clone(),
            source_information: self.source_information.clone(),
        }
    }
}

impl PTaggedValue {
    /// `withProfile(resolved)`: this tagged value with its tag's profile replaced (the same value when unchanged).
    pub fn with_profile(&self, resolved: &JStr) -> PTaggedValue {
        PTaggedValue {
            tag: Box::new(PTag {
                profile: resolved.clone(),
                value: self.tag.value.clone(),
                profile_source_information: self.tag.profile_source_information.clone(),
                source_information: self.tag.source_information.clone(),
            }),
            value: self.value.clone(),
            multi_line: self.multi_line,
            source_information: self.source_information.clone(),
        }
    }
}

impl KeyExpression {
    /// `withValue(v)`.
    pub fn with_value(&self, value: ValueSpecification) -> KeyExpression {
        KeyExpression {
            value,
            is_add: self.is_add,
            is_local: self.is_local,
        }
    }
}

impl AppliedFunction {
    /// `withParameters(ps)`: every other component kept, the position and written details included.
    pub fn with_parameters(&self, parameters: Arc<[ValueSpecification]>) -> AppliedFunction {
        AppliedFunction {
            function: self.function.clone(),
            parameters,
            referents: self.referents.clone(),
            pos: self.pos.clone(),
            property_call: self.property_call,
            grouped: self.grouped,
            infix: self.infix,
            island: self.island,
            f_control: self.f_control.clone(),
            owner_class: self.owner_class.clone(),
        }
    }
}

impl PathLiteral {
    /// `withChildren([desugared])`: the literal with its desugared lambda replaced, every wire piece kept.
    pub fn with_desugared(&self, desugared: Arc<LambdaFunction>) -> PathLiteral {
        PathLiteral {
            start_type: self.start_type.clone(),
            segments: self.segments.clone(),
            desugared,
            alias: self.alias.clone(),
            has_dated_segment: self.has_dated_segment,
            pos: self.pos.clone(),
            literal_length: self.literal_length,
            line_starts: self.line_starts.clone(),
        }
    }
}

impl GraphFetchLiteral {
    /// `arguments()`: every node's parameters, the property trees' first, then each subtype tree's, depth first.
    pub fn arguments(&self) -> Vec<ValueSpecification> {
        let mut out = Vec::new();
        collect(&self.sub_trees, &mut out);
        for st in self.sub_type_trees.iter() {
            collect(&st.sub_trees, &mut out);
        }
        out
    }

    /// `withArguments(args)`: the tree with its nodes' parameters replaced, in [`arguments`](Self::arguments)' order;
    /// `Err` with Java's `IllegalArgumentException` message when the count differs.
    pub fn with_arguments(&self, args: &[ValueSpecification]) -> Result<GraphFetchLiteral, String> {
        let mut next = 0usize;
        let nodes = replace(&self.sub_trees, args, &mut next);
        let mut sub_types: Vec<Box<GraphFetchLiteralSubTypeNode>> = Vec::with_capacity(self.sub_type_trees.len());
        for st in self.sub_type_trees.iter() {
            sub_types.push(Box::new(GraphFetchLiteralSubTypeNode {
                sub_type_class: st.sub_type_class.clone(),
                pos: st.pos.clone(),
                sub_trees: replace(&st.sub_trees, args, &mut next),
            }));
        }
        if next != args.len() {
            return Err(format!(
                "a graph-fetch tree has {next} argument(s), given {}",
                args.len()
            ));
        }
        Ok(GraphFetchLiteral {
            class_name: self.class_name.clone(),
            sub_trees: nodes.into(),
            sub_type_trees: sub_types.into(),
            pos: self.pos.clone(),
        })
    }

    /// `withClassNames(rename)`: every class name renamed, in Java's order -- each subtype tree's class then its nodes'
    /// subtypes, then the root class, then the property trees' subtypes -- the first refusal returned.
    pub fn with_class_names<E>(
        &self,
        rename: &mut impl FnMut(&JStr) -> Result<JStr, E>,
    ) -> Result<GraphFetchLiteral, E> {
        let mut sub_types: Vec<Box<GraphFetchLiteralSubTypeNode>> = Vec::with_capacity(self.sub_type_trees.len());
        for st in self.sub_type_trees.iter() {
            let class = rename(&st.sub_type_class)?;
            sub_types.push(Box::new(GraphFetchLiteralSubTypeNode {
                sub_type_class: class,
                pos: st.pos.clone(),
                sub_trees: renamed(&st.sub_trees, rename)?,
            }));
        }
        let class_name = rename(&self.class_name)?;
        let sub_trees = renamed(&self.sub_trees, rename)?;
        Ok(GraphFetchLiteral {
            class_name,
            sub_trees: sub_trees.into(),
            sub_type_trees: sub_types.into(),
            pos: self.pos.clone(),
        })
    }
}

/// Whether `discriminator` is `opener`, a colon, and a profile (Java's `startsWith(opener + ":")`).
fn opens_a_profile(discriminator: &[u16], opener: &str) -> bool {
    starts_with(discriminator, opener) && discriminator.get(opener.len()) == Some(&u16::from(b':'))
}

#[allow(clippy::vec_box)] // the record's own list type (generated: a node held as a Box)
fn renamed<E>(
    nodes: &[Box<GraphFetchLiteralNode>],
    rename: &mut impl FnMut(&JStr) -> Result<JStr, E>,
) -> Result<Vec<Box<GraphFetchLiteralNode>>, E> {
    crate::stack::check();
    let mut out = Vec::with_capacity(nodes.len());
    for n in nodes {
        let sub_type = match &n.sub_type {
            None => None,
            Some(s) => Some(rename(s)?),
        };
        out.push(Box::new(GraphFetchLiteralNode {
            property: n.property.clone(),
            pos: n.pos.clone(),
            parameters: n.parameters.clone(),
            alias: n.alias.clone(),
            sub_type,
            sub_trees: renamed(&n.sub_trees, rename)?,
        }));
    }
    Ok(out)
}

fn collect(nodes: &[Box<GraphFetchLiteralNode>], out: &mut Vec<ValueSpecification>) {
    for n in nodes {
        out.extend(n.parameters.iter().cloned());
        collect(&n.sub_trees, out);
    }
}

#[allow(clippy::vec_box)] // the record's own list type (generated: a node held as a Box)
fn replace(
    nodes: &[Box<GraphFetchLiteralNode>],
    args: &[ValueSpecification],
    next: &mut usize,
) -> Vec<Box<GraphFetchLiteralNode>> {
    crate::stack::check();
    let mut out = Vec::with_capacity(nodes.len());
    for n in nodes {
        let end = (*next + n.parameters.len()).min(args.len());
        let params = args[(*next).min(end)..end].to_vec();
        *next += n.parameters.len();
        out.push(Box::new(GraphFetchLiteralNode {
            property: n.property.clone(),
            pos: n.pos.clone(),
            parameters: params,
            alias: n.alias.clone(),
            sub_type: n.sub_type.clone(),
            sub_trees: replace(&n.sub_trees, args, next),
        }));
    }
    out
}
