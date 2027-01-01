// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * Connections and runtimes read back -- the mirror of {@link ProtocolEmitter}'s {@code connection},
 * {@code connectionValue}, {@code runtime} and {@code runtimeArrays} rules, of
 * {@link ConnectionEmitters} (auth strategies, datasource specifications, mapper post-processors) and of
 * {@link AuthSpecEmitter} (the authentication-module islands and their vault secrets). Each object is one switch
 * over its fields ({@link Fields}).
 */
final class ConnectionReader {

    private ConnectionReader() {
    }

    static Protocol.Element connection(Fields w) {
        String pkg = null;
        String name = null;
        Protocol.PConnectionValue value = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "connectionValue" -> value = connectionValue(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PConnection(w.need(pkg, "package"), w.need(name, "name"),
                w.need(value, "connectionValue"), pos);
    }

    /** {@code _type:"runtime"}: the element and its runtime value share one span. */
    static Protocol.Element runtime(Fields w) {
        String pkg = null;
        String name = null;
        RuntimeValue value = null;
        SourceInfo outer = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "runtimeValue" -> {
                    Fields v = w.obj();
                    String kind = v.type();
                    boolean single = "localEngineRuntime".equals(kind);
                    if (!single && !"engineRuntime".equals(kind)) {
                        throw v.refuseHere("no reader rule for runtime value _type '" + kind + "'");
                    }
                    value = v.read(x -> runtimeValue(x, single));
                }
                case "sourceInformation" -> outer = w.span();
                default -> throw w.unknown();
            }
        }
        RuntimeValue v = w.need(value, "runtimeValue");
        StoreReader.sameSpan(v.pos(), outer, "runtime");
        Arrays arrays = v.arrays();
        return new Protocol.PRuntime(w.need(pkg, "package"), w.need(name, "name"), v.single(), arrays.mappings(),
                arrays.connections(), arrays.connectionStores(), outer);
    }

    private record RuntimeValue(boolean single, Arrays arrays, @com.legend.base.Nullable SourceInfo pos) {
    }

    private static RuntimeValue runtimeValue(Fields v, boolean single) {
        List<Protocol.PConnectionStores> connectionStores = null;
        List<Protocol.PStoreConnections> connections = null;
        List<Protocol.PPointer> mappings = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "connectionStores" -> connectionStores = connectionStores(v);
                case "connections" -> connections = connections(v);
                case "mappings" -> mappings = mappings(v);
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        return new RuntimeValue(single, new Arrays(orEmpty(connectionStores), orEmpty(connections), orEmpty(mappings)),
                pos);
    }

    /** The engineRuntime arrays every runtime shape writes: connectionStores, connections, mappings; each empty when
     *  older JSON leaves it out, as the engine's {@code EngineRuntime} starts it. */
    record Arrays(List<Protocol.PConnectionStores> connectionStores, List<Protocol.PStoreConnections> connections,
            List<Protocol.PPointer> mappings) {
    }

    /** The field's value, a runtime's {@code connectionStores}. */
    static List<Protocol.PConnectionStores> connectionStores(Fields v) {
        return v.objects("connection stores", ConnectionReader::connectionStoresOf);
    }

    /** The field's value, a runtime's {@code connections}. */
    static List<Protocol.PStoreConnections> connections(Fields v) {
        return v.objects("store connections", ConnectionReader::storeConnections);
    }

    /** The field's value, a runtime's {@code mappings}. */
    static List<Protocol.PPointer> mappings(Fields v) {
        return v.list(DomainReader::pointer);
    }

    private static Protocol.PConnectionStores connectionStoresOf(Fields c) {
        Protocol.PConnectionValue pointer = null;
        List<Protocol.PStorePointer> stores = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "connectionPointer" -> pointer = connectionValue(c.value());
                case "storePointers" -> stores = c.objects("store pointer", ConnectionReader::storePointer);
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        return new Protocol.PConnectionStores(c.need(pointer, "connectionPointer"), c.need(stores, "storePointers"),
                pos);
    }

    private static Protocol.PStorePointer storePointer(Fields p) {
        String path = null;
        SourceInfo pos = null;
        String type = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "path" -> path = p.str();
                case "sourceInformation" -> pos = p.span();
                case "type" -> type = p.str();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PStorePointer(p.need(path, "path"), pos, type);
    }

    private static Protocol.PStoreConnections storeConnections(Fields s) {
        Protocol.PPointer store = null;
        List<Protocol.PIdentifiedConnection> connections = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "store" -> store = DomainReader.pointer(s.value());
                case "storeConnections" -> connections = s.objects("identified connection",
                        ConnectionReader::identifiedConnection);
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PStoreConnections(s.need(store, "store"), s.need(connections, "storeConnections"), pos);
    }

    private static Protocol.PIdentifiedConnection identifiedConnection(Fields i) {
        String id = null;
        Protocol.PConnectionValue connection = null;
        SourceInfo pos = null;
        for (String k; (k = i.next()) != null; ) {
            switch (k) {
                case "id" -> id = i.str();
                case "connection" -> connection = connectionValue(i.value());
                case "sourceInformation" -> pos = i.span();
                default -> throw i.unknown();
            }
        }
        return new Protocol.PIdentifiedConnection(i.need(id, "id"), i.need(connection, "connection"), pos);
    }

    // ---------------------------------------------------------------------
    // Connection values
    // ---------------------------------------------------------------------

    /** The reader rule for each connection-value {@code _type}. */
    private static final Map<String, Function<Fields, Protocol.PConnectionValue>> VALUES = Map.of(
            "connectionPointer", ConnectionReader::connectionPointer,
            "JsonModelConnection", w -> modelConnection(w, true),
            "XmlModelConnection", w -> modelConnection(w, false),
            "ModelChainConnection", ConnectionReader::modelChain,
            "serviceStore", ConnectionReader::serviceStore,
            "deephavenConnection", ConnectionReader::deephaven,
            "elasticsearch7StoreConnection", ConnectionReader::elasticsearch,
            "MongoDBConnection", ConnectionReader::mongo,
            "RelationalDatabaseConnection", ConnectionReader::relational);

    /** A connection value, the cursor at it. */
    static Protocol.PConnectionValue connectionValue(JsonCursor c) {
        Fields w = Fields.open(c, "connection value");
        return w.read(VALUES, w.type(), "connection value");
    }

    private static Protocol.PConnectionValue connectionPointer(Fields w) {
        String connection = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "connection" -> connection = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PConnectionPointer(w.need(connection, "connection"), pos);
    }

    private static Protocol.PConnectionValue modelConnection(Fields w, boolean json) {
        String cls = null;
        SourceInfo classPos = null;
        String element = null;
        String url = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "class" -> cls = w.str();
                case "classSourceInformation" -> classPos = w.span();
                case "element" -> element = w.str();
                case "url" -> url = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        String c = w.need(cls, "class");
        String u = w.need(url, "url");
        return json ? new Protocol.PJsonModelConnection(c, classPos, element, u, pos)
                : new Protocol.PXmlModelConnection(c, classPos, element, u, pos);
    }

    private static Protocol.PConnectionValue modelChain(Fields w) {
        String element = null;
        List<String> mappings = null;
        SourceInfo mappingsPos = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "element" -> element = w.str();
                case "mappings" -> mappings = w.strings();
                case "mappingsSourceInformation" -> mappingsPos = w.span();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PModelChainConnection(element, w.need(mappings, "mappings"), mappingsPos, pos);
    }

    private static Protocol.PConnectionValue serviceStore(Fields w) {
        String baseUrl = null;
        String element = null;
        SourceInfo elementPos = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "baseUrl" -> baseUrl = w.str();
                case "element" -> element = w.str();
                case "elementSourceInformation" -> elementPos = w.span();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PServiceStoreConnection(w.need(baseUrl, "baseUrl"), element, elementPos, pos);
    }

    /** A {@code sourceSpec}: its {@code url}. */
    private static String sourceSpecUrl(Fields spec) {
        String url = null;
        for (String k; (k = spec.next()) != null; ) {
            if (k.equals("url")) {
                url = spec.str();
            } else {
                throw spec.unknown();
            }
        }
        return spec.need(url, "url");
    }

    private static Protocol.PConnectionValue deephaven(Fields w) {
        String psk = null;
        String url = null;
        String element = null;
        SourceInfo elementPos = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "authSpec" -> psk = w.obj(ConnectionReader::presharedKey);
                case "sourceSpec" -> url = w.obj(ConnectionReader::sourceSpecUrl);
                case "element" -> element = w.str();
                case "elementSourceInformation" -> elementPos = w.span();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDeephavenConnection(w.need(url, "sourceSpec"), w.need(psk, "authSpec"), element,
                elementPos, pos);
    }

    private static String presharedKey(Fields auth) {
        auth.type("PSK");
        String psk = null;
        for (String k; (k = auth.next()) != null; ) {
            if (k.equals("psk")) {
                psk = auth.str();
            } else {
                throw auth.unknown();
            }
        }
        return auth.need(psk, "psk");
    }

    private static Protocol.PConnectionValue elasticsearch(Fields w) {
        String url = null;
        String element = null;
        SourceInfo elementPos = null;
        Protocol.PAuthSpecValue auth = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "sourceSpec" -> url = w.obj(ConnectionReader::sourceSpecUrl);
                case "element" -> element = w.str();
                case "elementSourceInformation" -> elementPos = w.span();
                case "authSpec" -> auth = authSpec(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PElasticsearchConnection(w.need(element, "element"), elementPos, w.need(url, "sourceSpec"),
                w.need(auth, "authSpec"), pos);
    }

    private record MongoSource(String database, List<Protocol.PMongoServerUrl> urls) {
    }

    private static Protocol.PConnectionValue mongo(Fields w) {
        boolean type = false;
        MongoSource source = null;
        Protocol.PAuthSpecValue auth = null;
        String element = null;
        SourceInfo elementPos = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "type" -> {
                    w.constant("MongoDb");
                    type = true;
                }
                case "dataSourceSpecification" -> source = w.obj(ConnectionReader::mongoSource);
                case "authenticationSpecification" -> auth = authSpec(w.value());
                case "element" -> element = w.str();
                case "elementSourceInformation" -> elementPos = w.span();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(type, "type");
        MongoSource s = w.need(source, "dataSourceSpecification");
        return new Protocol.PMongoDbConnection(s.database(), s.urls(), w.need(auth, "authenticationSpecification"),
                element, elementPos, pos);
    }

    private static MongoSource mongoSource(Fields ds) {
        String database = null;
        List<Protocol.PMongoServerUrl> urls = null;
        for (String k; (k = ds.next()) != null; ) {
            switch (k) {
                case "databaseName" -> database = ds.str();
                case "serverURLs" -> urls = ds.objects("MongoDB server URL", ConnectionReader::mongoUrl);
                default -> throw ds.unknown();
            }
        }
        return new MongoSource(ds.need(database, "databaseName"), ds.need(urls, "serverURLs"));
    }

    private static Protocol.PMongoServerUrl mongoUrl(Fields u) {
        String baseUrl = null;
        Long port = null;
        for (String k; (k = u.next()) != null; ) {
            switch (k) {
                case "baseUrl" -> baseUrl = u.str();
                case "port" -> port = u.lng();
                default -> throw u.unknown();
            }
        }
        return new Protocol.PMongoServerUrl(u.need(baseUrl, "baseUrl"), u.need(port, "port"));
    }

    /** A relational database connection: {@code databaseType} written twice ({@code type} too). */
    private static Protocol.PConnectionValue relational(Fields w) {
        String databaseType = null;
        String type = null;
        boolean postWithParameter = false;
        List<Protocol.PPostProcessor> post = null;
        Protocol.PAuthStrategy auth = null;
        Protocol.PDatasourceSpec datasource = null;
        String element = null;
        SourceInfo elementPos = null;
        Boolean localMode = null;
        List<Protocol.PGenerationFeaturesConfig> configs = null;
        Long timeout = null;
        Boolean quoteIdentifiers = null;
        String timeZone = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "databaseType" -> databaseType = w.str();
                case "type" -> type = w.str();
                case "postProcessorWithParameter" -> {
                    w.emptyArray();
                    postWithParameter = true;
                }
                case "postProcessors" -> post = w.nonEmpty(w.list(ConnectionReader::postProcessor));
                case "authenticationStrategy" -> auth = authStrategy(w.value());
                case "datasourceSpecification" -> datasource = DatasourceReader.datasourceSpec(w.value());
                case "element" -> element = w.str();
                case "elementSourceInformation" -> elementPos = w.span();
                case "localMode" -> localMode = w.bool();
                case "queryGenerationConfigs" -> configs = w.objects("generation features config",
                        ConnectionReader::generationConfig);
                case "queryTimeOutInSeconds" -> timeout = w.lng();
                case "quoteIdentifiers" -> quoteIdentifiers = w.bool();
                case "timeZone" -> timeZone = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        String dbType = w.need(databaseType, "databaseType");
        String t = w.need(type, "type");
        if (!t.equals(dbType)) {
            throw Fields.refuse(w.where() + ".type is '" + t + "', the only readable value is '" + dbType + "'");
        }
        w.need(postWithParameter, "postProcessorWithParameter");
        return new Protocol.PRelationalDatabaseConnection(w.need(auth, "authenticationStrategy"), dbType,
                w.need(datasource, "datasourceSpecification"), element, elementPos, localMode, orEmpty(post), configs,
                timeout, quoteIdentifiers, timeZone, pos);
    }

    private static Protocol.PGenerationFeaturesConfig generationConfig(Fields g) {
        g.type("generationFeaturesConfig");
        List<String> enabled = null;
        List<String> disabled = null;
        SourceInfo pos = null;
        for (String k; (k = g.next()) != null; ) {
            switch (k) {
                case "enabled" -> enabled = g.strings();
                case "disabled" -> disabled = g.strings();
                case "sourceInformation" -> pos = g.span();
                default -> throw g.unknown();
            }
        }
        return new Protocol.PGenerationFeaturesConfig(g.need(enabled, "enabled"), g.need(disabled, "disabled"), pos);
    }

    private static Protocol.PPostProcessor postProcessor(JsonCursor c) {
        Fields p = Fields.open(c, "post-processor");
        String type = p.type();
        boolean mapper = "mapper".equals(type);
        boolean relationalMapper = "relationalMapper".equals(type);
        boolean cte = "ExtractSubQueriesAsCTEsPostProcessor".equals(type);
        if (!mapper && !relationalMapper && !cte) {
            throw p.refuseHere("no reader rule for post-processor _type '" + type + "'");
        }
        return p.read(x -> {
            List<Protocol.PMapper> mappers = null;
            List<Protocol.PPointer> relationalMappers = null;
            for (String k; (k = x.next()) != null; ) {
                if (mapper && k.equals("mappers")) {
                    mappers = x.list(ConnectionReader::mapper);
                } else if (relationalMapper && k.equals("relationalMappers")) {
                    relationalMappers = x.list(DomainReader::pointer);
                } else {
                    throw x.unknown();
                }
            }
            if (mapper) {
                return new Protocol.PMapperPostProcessor(x.need(mappers, "mappers"));
            }
            if (relationalMapper) {
                return new Protocol.PRelationalMapperPostProcessor(x.need(relationalMappers, "relationalMappers"));
            }
            return new Protocol.PExtractSubQueriesAsCtesPostProcessor();
        });
    }

    /** A table mapper's schema pair rides a NESTED {@code schema} object on the wire. */
    private static Protocol.PMapper mapper(JsonCursor c) {
        Fields m = Fields.open(c, "mapper");
        String type = m.type();
        boolean table = "table".equals(type);
        if (!table && !"schema".equals(type)) {
            throw m.refuseHere("no reader rule for mapper _type '" + type + "'");
        }
        return m.read(x -> {
            String from = null;
            String to = null;
            String[] schema = null;
            for (String k; (k = x.next()) != null; ) {
                switch (k) {
                    case "from" -> from = x.str();
                    case "to" -> to = x.str();
                    case "schema" -> {
                        if (!table) {
                            throw x.unknown();
                        }
                        schema = x.obj(ConnectionReader::schemaPair);
                    }
                    default -> throw x.unknown();
                }
            }
            String f = x.need(from, "from");
            String t = x.need(to, "to");
            if (!table) {
                return new Protocol.PSchemaMapper(f, t);
            }
            String[] s = x.need(schema, "schema");
            return new Protocol.PTableMapper(f, t, s[0], s[1]);
        });
    }

    /** A table mapper's {@code schema}: its {@code from} and {@code to}. */
    private static String[] schemaPair(Fields s) {
        s.type("schema");
        String from = null;
        String to = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "from" -> from = s.str();
                case "to" -> to = s.str();
                default -> throw s.unknown();
            }
        }
        return new String[] {s.need(from, "from"), s.need(to, "to")};
    }

    // ---------------------------------------------------------------------
    // Authentication strategies
    // ---------------------------------------------------------------------

    /** The reader rule for each relational authentication strategy {@code _type}. */
    private static final Map<String, Function<Fields, Protocol.PAuthStrategy>> STRATEGIES = Map.ofEntries(
            Map.entry("h2Default", w -> new Protocol.PH2Default(spanOnly(w))),
            Map.entry("test", w -> new Protocol.PTestAuth(spanOnly(w))),
            Map.entry("userNamePassword", ConnectionReader::userNamePassword),
            Map.entry("oauth", ConnectionReader::oauth),
            Map.entry("delegatedKerberos", ConnectionReader::delegatedKerberos),
            Map.entry("snowflakePublic", ConnectionReader::snowflakePublic),
            Map.entry("gcpApplicationDefaultCredentials", w -> new Protocol.PGCPApplicationDefaultCredentials(
                    spanOnly(w))),
            Map.entry("apiToken", ConnectionReader::apiToken),
            Map.entry("middleTierUserNamePassword", ConnectionReader::middleTier),
            Map.entry("TrinoDelegatedKerberosAuth", ConnectionReader::trinoKerberos),
            Map.entry("gcpWorkloadIdentityFederation", ConnectionReader::gcpWorkloadIdentity),
            // lite's own (docs/ONE_CONNECTION_DESK_2026_10_28.md D1): a key's vault reference, never the key
            Map.entry("preSharedKey", ConnectionReader::preSharedKey));

    /** An authentication strategy, the cursor at it. */
    static Protocol.PAuthStrategy authStrategy(JsonCursor c) {
        Fields w = Fields.open(c, "authentication strategy");
        return w.read(STRATEGIES, w.type(), "authentication strategy");
    }

    /** An object of no field but its span. */
    private static @com.legend.base.Nullable SourceInfo spanOnly(Fields w) {
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals("sourceInformation")) {
                pos = w.span();
            } else {
                throw w.unknown();
            }
        }
        return pos;
    }

    private static Protocol.PAuthStrategy userNamePassword(Fields w) {
        String base = null;
        String user = null;
        String password = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "baseVaultReference" -> base = w.str();
                case "userNameVaultReference" -> user = w.str();
                case "passwordVaultReference" -> password = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PUserNamePassword(base, w.need(user, "userNameVaultReference"),
                w.need(password, "passwordVaultReference"), pos);
    }

    private static Protocol.PAuthStrategy oauth(Fields w) {
        String key = null;
        String scope = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "oauthKey" -> key = w.str();
                case "scopeName" -> scope = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.POAuth(w.need(key, "oauthKey"), w.need(scope, "scopeName"), pos);
    }

    private static Protocol.PAuthStrategy delegatedKerberos(Fields w) {
        String principal = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "serverPrincipal" -> principal = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDelegatedKerberos(principal, pos);
    }

    private static Protocol.PAuthStrategy snowflakePublic(Fields w) {
        String passPhrase = null;
        String privateKey = null;
        String user = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "passPhraseVaultReference" -> passPhrase = w.str();
                case "privateKeyVaultReference" -> privateKey = w.str();
                case "publicUserName" -> user = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PSnowflakePublic(w.need(passPhrase, "passPhraseVaultReference"),
                w.need(privateKey, "privateKeyVaultReference"), w.need(user, "publicUserName"), pos);
    }

    private static Protocol.PAuthStrategy apiToken(Fields w) {
        String token = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "apiToken" -> token = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PApiToken(w.need(token, "apiToken"), pos);
    }

    private static Protocol.PAuthStrategy preSharedKey(Fields w) {
        String reference = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "keyVaultReference" -> reference = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PPreSharedKey(w.need(reference, "keyVaultReference"), pos);
    }

    private static Protocol.PAuthStrategy middleTier(Fields w) {
        String reference = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "vaultReference" -> reference = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PMiddleTierUserNamePassword(w.need(reference, "vaultReference"), pos);
    }

    private static Protocol.PAuthStrategy trinoKerberos(Fields w) {
        String service = null;
        Boolean canonical = null;
        String principal = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "kerberosRemoteServiceName" -> service = w.str();
                case "kerberosUseCanonicalHostname" -> canonical = w.bool();
                case "serverPrincipal" -> principal = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PTrinoKerberosAuth(service, canonical, principal, pos);
    }

    private static Protocol.PAuthStrategy gcpWorkloadIdentity(Fields w) {
        List<String> scopes = null;
        String email = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "additionalGcpScopes" -> scopes = w.strings();
                case "serviceAccountEmail" -> email = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PGcpWifAuth(scopes, w.need(email, "serviceAccountEmail"), pos);
    }

    // ---------------------------------------------------------------------
    // Authentication-module islands and secrets
    // ---------------------------------------------------------------------

    /** The reader rule for each authentication-module island {@code _type}. */
    private static final Map<String, Function<Fields, Protocol.PAuthSpecValue>> AUTH_SPECS = Map.of(
            "userPassword", ConnectionReader::userPassword,
            "apiKey", ConnectionReader::apiKey,
            "kerberos", w -> new Protocol.PKerberosAuth(spanOnly(w)),
            "PSK", w -> new Protocol.PPskAuth(presharedKeyValue(w)),
            "gcpWithAWSIdP", ConnectionReader::gcpWif,
            "encryptedPrivateKey", ConnectionReader::encryptedPrivateKey);

    /** An authentication specification, the cursor at it. */
    static Protocol.PAuthSpecValue authSpec(JsonCursor c) {
        Fields w = Fields.open(c, "authentication specification");
        return w.read(AUTH_SPECS, w.type(), "authentication specification");
    }

    /** A {@code PSK} island's key: its one field. */
    private static String presharedKeyValue(Fields w) {
        String psk = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals("psk")) {
                psk = w.str();
            } else {
                throw w.unknown();
            }
        }
        return w.need(psk, "psk");
    }

    private static Protocol.PAuthSpecValue userPassword(Fields w) {
        String user = null;
        Protocol.PVaultSecret password = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "username" -> user = w.str();
                case "password" -> password = vaultSecret(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PMongoAuth(w.need(user, "username"), w.need(password, "password"), pos);
    }

    private static Protocol.PAuthSpecValue apiKey(Fields w) {
        String keyName = null;
        String location = null;
        Protocol.PVaultSecret value = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "keyName" -> keyName = w.str();
                case "location" -> location = w.str();
                case "value" -> value = vaultSecret(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PApiKeyAuth(w.need(keyName, "keyName"), w.need(location, "location"),
                w.need(value, "value"), pos);
    }

    private static Protocol.PAuthSpecValue encryptedPrivateKey(Fields w) {
        String user = null;
        Protocol.PVaultSecret key = null;
        Protocol.PVaultSecret passphrase = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "userName" -> user = w.str();
                case "privateKey" -> key = vaultSecret(w.value());
                case "passphrase" -> passphrase = vaultSecret(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PEpkAuth(w.need(user, "userName"), w.need(key, "privateKey"),
                w.need(passphrase, "passphrase"), pos);
    }

    private record IdP(String accountId, Protocol.PAwsCredentials credentials, String region, String role) {
    }

    private record Workload(String poolId, String projectNumber, String providerId) {
    }

    private static Protocol.PAuthSpecValue gcpWif(Fields w) {
        boolean scopes = false;
        IdP idp = null;
        Workload workload = null;
        String email = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "additionalGcpScopes" -> {
                    w.emptyArray();
                    scopes = true;
                }
                case "idPConfiguration" -> idp = w.obj(ConnectionReader::idp);
                case "workloadConfiguration" -> workload = w.obj(ConnectionReader::workload);
                case "serviceAccountEmail" -> email = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(scopes, "additionalGcpScopes");
        IdP i = w.need(idp, "idPConfiguration");
        Workload l = w.need(workload, "workloadConfiguration");
        return new Protocol.PGcpWifIslandAuth(w.need(email, "serviceAccountEmail"), i.accountId(), i.region(),
                i.role(), i.credentials(), l.projectNumber(), l.providerId(), l.poolId(), pos);
    }

    private static IdP idp(Fields idp) {
        String accountId = null;
        Protocol.PAwsCredentials creds = null;
        String region = null;
        String role = null;
        for (String k; (k = idp.next()) != null; ) {
            switch (k) {
                case "accountId" -> accountId = idp.str();
                case "awsCredentials" -> creds = awsCredentials(idp.value());
                case "region" -> region = idp.str();
                case "role" -> role = idp.str();
                default -> throw idp.unknown();
            }
        }
        return new IdP(idp.need(accountId, "accountId"), idp.need(creds, "awsCredentials"),
                idp.need(region, "region"), idp.need(role, "role"));
    }

    private static Workload workload(Fields wl) {
        String poolId = null;
        String projectNumber = null;
        String providerId = null;
        for (String k; (k = wl.next()) != null; ) {
            switch (k) {
                case "poolId" -> poolId = wl.str();
                case "projectNumber" -> projectNumber = wl.str();
                case "providerId" -> providerId = wl.str();
                default -> throw wl.unknown();
            }
        }
        return new Workload(wl.need(poolId, "poolId"), wl.need(projectNumber, "projectNumber"),
                wl.need(providerId, "providerId"));
    }

    private static Protocol.PAwsCredentials awsCredentials(JsonCursor cursor) {
        Fields c = Fields.open(cursor, "AWS credentials");
        String type = c.type();
        boolean isDefault = "awsDefault".equals(type);
        boolean isStatic = "awsStatic".equals(type);
        boolean role = "awsSTSAssumeRole".equals(type);
        if (!isDefault && !isStatic && !role) {
            throw c.refuseHere("no reader rule for AWS credentials _type '" + type + "'");
        }
        return c.read(x -> {
            Protocol.PMongoSecret accessKey = null;
            Protocol.PMongoSecret secretKey = null;
            String roleArn = null;
            String sessionName = null;
            Protocol.PAwsCredentials inner = null;
            SourceInfo pos = null;
            for (String k; (k = x.next()) != null; ) {
                if (isStatic && k.equals("accessKeyId")) {
                    accessKey = mongoSecret(x.value());
                } else if (isStatic && k.equals("secretAccessKey")) {
                    secretKey = mongoSecret(x.value());
                } else if (role && k.equals("roleArn")) {
                    roleArn = x.str();
                } else if (role && k.equals("roleSessionName")) {
                    sessionName = x.str();
                } else if (role && k.equals("awsCredentials")) {
                    inner = awsCredentials(x.value());
                } else if (!isDefault && k.equals("sourceInformation")) {
                    pos = x.span();
                } else {
                    throw x.unknown();
                }
            }
            if (isDefault) {
                return new Protocol.PAwsDefault();
            }
            if (isStatic) {
                return new Protocol.PAwsStatic(x.need(accessKey, "accessKeyId"), x.need(secretKey, "secretAccessKey"),
                        pos);
            }
            return new Protocol.PAwsStsRole(x.need(roleArn, "roleArn"), x.need(sessionName, "roleSessionName"),
                    x.need(inner, "awsCredentials"), pos);
        });
    }

    /**
     * A vault secret, the cursor at it: the AWS secrets-manager shape (no span of its own; its credentials carry the
     * kind and an optional span), or a single-field secret whose one field (its kind's key) sits alphabetically
     * around {@code sourceInformation}.
     */
    static Protocol.PVaultSecret vaultSecret(JsonCursor c) {
        Fields s = Fields.open(c, "vault secret");
        String kind = s.type();
        if (kind == null) {
            throw s.refuseHere("a vault secret without its _type");
        }
        if ("awssecretsmanager".equals(kind)) {
            return s.read(ConnectionReader::awsSecret);
        }
        return s.read(x -> {
            SourceInfo span = null;
            String fieldKey = null;
            String value = null;
            for (String k; (k = x.next()) != null; ) {
                if (k.equals("sourceInformation")) {
                    span = x.span();
                } else {
                    if (fieldKey != null && !fieldKey.equals(k)) {
                        throw x.refuseHere("a '" + kind + "' secret with two value fields: " + fieldKey + ", " + k);
                    }
                    fieldKey = k;
                    value = x.str();
                }
            }
            if (fieldKey == null) {
                throw x.refuseHere("a '" + kind + "' secret without its value field");
            }
            return new Protocol.PMongoSecret(kind, fieldKey, java.util.Objects.requireNonNull(value), span);
        });
    }

    private record AwsCredentialKeys(String kind, Protocol.@com.legend.base.Nullable PMongoSecret accessKey,
            Protocol.@com.legend.base.Nullable PMongoSecret secretKey, @com.legend.base.Nullable SourceInfo pos) {
    }

    private static Protocol.PVaultSecret awsSecret(Fields s) {
        AwsCredentialKeys creds = null;
        String secretId = null;
        String versionId = null;
        String versionStage = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "awsCredentials" -> creds = s.obj(ConnectionReader::awsCredentialKeys);
                case "secretId" -> secretId = s.str();
                case "versionId" -> versionId = s.str();
                case "versionStage" -> versionStage = s.str();
                default -> throw s.unknown();
            }
        }
        AwsCredentialKeys c = s.need(creds, "awsCredentials");
        return new Protocol.PAwsSecret(s.need(secretId, "secretId"), versionId, versionStage, c.kind(), c.accessKey(),
                c.secretKey(), c.pos());
    }

    private static AwsCredentialKeys awsCredentialKeys(Fields c) {
        String kind = c.type();
        if (kind == null) {
            throw c.refuseHere("AWS secret credentials without their _type");
        }
        Protocol.PMongoSecret accessKey = null;
        Protocol.PMongoSecret secretKey = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "accessKeyId" -> accessKey = mongoSecret(c.value());
                case "secretAccessKey" -> secretKey = mongoSecret(c.value());
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        return new AwsCredentialKeys(kind, accessKey, secretKey, pos);
    }

    private static Protocol.PMongoSecret mongoSecret(JsonCursor c) {
        if (vaultSecret(c) instanceof Protocol.PMongoSecret m) {
            return m;
        }
        throw Fields.refuse("an AWS credential key that is itself an AWS secret");
    }
}
