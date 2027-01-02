// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! A connection's data beyond its address: core's `com.legend.model.ConnectionData` and the members of
//! `ConnectionDefinition` that carry it (main's #161, 2026-12-06; the merge of main at 2a35b99442, stage D,
//! 2026-12-08). The records themselves are generated ([`crate::records`]); this module holds what Java writes by
//! hand around them: `ConnectionData.PRODUCT_SESSION_SETTINGS` and `declared(name)`, and `ConnectionDefinition`'s
//! `inRuntime(runtime, store, id)` and `withData(data)`. A connection the model declares carries the product's
//! session settings and its model name as an object reference names it (an element's path, or where a runtime writes
//! it); a door's connection data enters as an overlay of its model's connections
//! (`PureModelContext.withConnectionData`), which ports with its first Rust caller (ruling 11's overlay form). Not
//! ported with it, for the same caller: `ConnectionData.PRODUCT` (the session lite opens on a database no connection
//! declares, a test backend's) and the compact constructor's refusal of no session settings (every connection data
//! here is `declared`'s).

use std::sync::Arc;

use crate::JStr;
use crate::linked::list;
use crate::records::{
    ConnectionData, ConnectionDataSessionSetting, ConnectionDefinition, ConnectionDefinitionGenerationFeatures,
};

impl ConnectionData {
    /// `ConnectionData.PRODUCT_SESSION_SETTINGS`: the product's session settings, the ones every connection the model
    /// declares carries (H2's own defaults, declared: `MODE=REGULAR`, `DEFAULT_NULL_ORDERING=LOW`).
    pub fn product_session_settings() -> Arc<[Arc<ConnectionDataSessionSetting>]> {
        list(vec![
            Arc::new(ConnectionDataSessionSetting {
                name: JStr::from("MODE"),
                value: JStr::from("REGULAR"),
            }),
            Arc::new(ConnectionDataSessionSetting {
                name: JStr::from("DEFAULT_NULL_ORDERING"),
                value: JStr::from("LOW"),
            }),
        ])
    }

    /// `ConnectionData.declared(name)`: a connection the model declares, as the model declares it -- the product's
    /// session settings, and its model name as an object reference names it (`name`: an element's path, or where a
    /// runtime writes it, [`ConnectionDefinition::in_runtime`]).
    pub fn declared(name: JStr) -> ConnectionData {
        ConnectionData {
            session_settings: ConnectionData::product_session_settings(),
            object_reference_name: Some(name),
        }
    }
}

impl ConnectionDefinitionGenerationFeatures {
    /// `GenerationFeatures.NONE`: no feature enabled, none disabled.
    pub fn none() -> Arc<ConnectionDefinitionGenerationFeatures> {
        Arc::new(ConnectionDefinitionGenerationFeatures {
            enabled: crate::linked::empty(),
            disabled: crate::linked::empty(),
        })
    }
}

impl ConnectionDefinition {
    /// `ConnectionDefinition.inRuntime(runtime, store, id)`: the name a project resolves a connection written inside a
    /// runtime by, where the runtime writes it, `runtime[store: id]`, as its grammar does; carried from where the
    /// runtime declares it (`FromProtocol`), never parsed back from the reserved name the connection is hoisted under.
    pub fn in_runtime(runtime: &JStr, store: &JStr, id: &JStr) -> JStr {
        crate::cat!(runtime, "[", store, ": ", id, "]")
    }

    /// `withData(data)`: this connection with a door's `data` (an overlay of the door's model, never the model's
    /// text).
    pub fn with_data(&self, data: ConnectionData) -> ConnectionDefinition {
        ConnectionDefinition {
            data: Arc::new(data),
            ..self.clone()
        }
    }
}
