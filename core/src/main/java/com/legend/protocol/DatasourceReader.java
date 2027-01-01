// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A relational connection's datasource specification read back -- the mirror of
 * {@link ConnectionEmitters#datasourceSpec} and {@code vendorDatasourceSpec}: fields alphabetical, nulls
 * omitted. The lite-only flavors (SQLite, the in-memory forms) have no wire shape and so no rule. Each object is one
 * switch over its fields ({@link Fields}).
 */
final class DatasourceReader {

    private DatasourceReader() {
    }

    /** The reader rule for each datasource-specification {@code _type}. */
    private static final Map<String, Function<Fields, Protocol.PDatasourceSpec>> SPECS = Map.ofEntries(
            Map.entry("h2Local", DatasourceReader::h2Local),
            Map.entry("duckDB", DatasourceReader::duckDb),
            // lite's own backends (docs/ONE_CONNECTION_DESK_2026_10_28.md D1): what lite's emitter writes for them
            Map.entry("sqlite", DatasourceReader::sqlite),
            Map.entry("deephaven", DatasourceReader::deephaven),
            Map.entry("kafka", DatasourceReader::kafka),
            Map.entry("files", DatasourceReader::files),
            Map.entry("simulated", DatasourceReader::simulated),
            Map.entry("iceberg", DatasourceReader::iceberg),
            Map.entry("h2Embedded", DatasourceReader::h2Embedded),
            Map.entry("static", DatasourceReader::staticSpec),
            Map.entry("snowflake", DatasourceReader::snowflake),
            Map.entry("spanner", DatasourceReader::spanner),
            Map.entry("redshift", DatasourceReader::redshift),
            Map.entry("athena", DatasourceReader::athena),
            Map.entry("aurora", DatasourceReader::aurora),
            Map.entry("globalAurora", DatasourceReader::globalAurora),
            Map.entry("memSql", DatasourceReader::memSql),
            Map.entry("oracle", DatasourceReader::oracle),
            Map.entry("Trino", DatasourceReader::trino),
            Map.entry("databricks", DatasourceReader::databricks),
            Map.entry("bigQuery", DatasourceReader::bigQuery));

    /** A datasource specification, the cursor at it. */
    static Protocol.PDatasourceSpec datasourceSpec(JsonCursor c) {
        Fields w = Fields.open(c, "datasource specification");
        return w.read(SPECS, w.type(), "datasource specification");
    }

    private static Protocol.PDatasourceSpec h2Local(Fields w) {
        String csv = null;
        List<String> sqls = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "testDataSetupCsv" -> csv = w.str();
                case "testDataSetupSqls" -> sqls = w.strings();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PH2Local(csv, sqls, pos);
    }

    private static Protocol.PDatasourceSpec duckDb(Fields w) {
        String path = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "path" -> path = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDuckDBSpec(path, pos);
    }

    private static Protocol.PDatasourceSpec sqlite(Fields w) {
        String path = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "path" -> path = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PSQLiteSpec(path, pos);
    }

    private static Protocol.PDatasourceSpec deephaven(Fields w) {
        String host = null;
        Long port = null;
        Boolean useTls = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "host" -> host = w.str();
                case "port" -> port = w.lng();
                case "useTls" -> useTls = w.bool();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDeephavenSpec(w.need(host, "host"), w.need(port, "port"), w.need(useTls, "useTls"), pos);
    }

    private static Protocol.PDatasourceSpec kafka(Fields w) {
        String bootstrapServers = null;
        String schemaRegistry = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "bootstrapServers" -> bootstrapServers = w.str();
                case "schemaRegistry" -> schemaRegistry = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PKafkaSpec(w.need(bootstrapServers, "bootstrapServers"), schemaRegistry, pos);
    }

    private static Protocol.PDatasourceSpec files(Fields w) {
        String location = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "location" -> location = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PFilesSpec(w.need(location, "location"), pos);
    }

    private static Protocol.PDatasourceSpec iceberg(Fields w) {
        String uri = null;
        String warehouse = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "uri" -> uri = w.str();
                case "warehouse" -> warehouse = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PIcebergSpec(w.need(uri, "uri"), w.need(warehouse, "warehouse"), pos);
    }

    private static Protocol.PDatasourceSpec simulated(Fields w) {
        String world = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "world" -> world = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PSimulatedSpec(w.need(world, "world"), pos);
    }

    private static Protocol.PDatasourceSpec h2Embedded(Fields w) {
        String database = null;
        String directory = null;
        Boolean autoServer = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "databaseName" -> database = w.str();
                case "directory" -> directory = w.str();
                case "autoServerMode" -> autoServer = w.bool();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PH2EmbeddedSpec(w.need(database, "databaseName"), w.need(directory, "directory"),
                w.need(autoServer, "autoServerMode"), pos);
    }

    private static Protocol.PDatasourceSpec staticSpec(Fields w) {
        String database = null;
        String host = null;
        Long port = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "databaseName" -> database = w.str();
                case "host" -> host = w.str();
                case "port" -> port = w.lng();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PStaticSpec(w.need(database, "databaseName"), w.need(host, "host"), w.need(port, "port"),
                pos);
    }

    private static Protocol.PDatasourceSpec snowflake(Fields w) {
        String accountName = null;
        String accountType = null;
        String cloudType = null;
        String databaseName = null;
        Boolean enableQueryTags = null;
        String nonProxyHosts = null;
        String organization = null;
        String proxyHost = null;
        String proxyPort = null;
        Boolean quotedIdentifiersIgnoreCase = null;
        String region = null;
        String role = null;
        String tempTableDb = null;
        String tempTableSchema = null;
        String warehouseName = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "accountName" -> accountName = w.str();
                case "accountType" -> accountType = w.str();
                case "cloudType" -> cloudType = w.str();
                case "databaseName" -> databaseName = w.str();
                case "enableQueryTags" -> enableQueryTags = w.bool();
                case "nonProxyHosts" -> nonProxyHosts = w.str();
                case "organization" -> organization = w.str();
                case "proxyHost" -> proxyHost = w.str();
                case "proxyPort" -> proxyPort = w.str();
                case "quotedIdentifiersIgnoreCase" -> quotedIdentifiersIgnoreCase = w.bool();
                case "region" -> region = w.str();
                case "role" -> role = w.str();
                case "tempTableDb" -> tempTableDb = w.str();
                case "tempTableSchema" -> tempTableSchema = w.str();
                case "warehouseName" -> warehouseName = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PSnowflakeSpec(w.need(accountName, "accountName"), accountType, cloudType,
                w.need(databaseName, "databaseName"), enableQueryTags, nonProxyHosts, organization, proxyHost,
                proxyPort, quotedIdentifiersIgnoreCase, w.need(region, "region"), role, tempTableDb, tempTableSchema,
                w.need(warehouseName, "warehouseName"), pos);
    }

    private static Protocol.PDatasourceSpec spanner(Fields w) {
        String databaseId = null;
        String instanceId = null;
        String projectId = null;
        String proxyHost = null;
        Long proxyPort = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "databaseId" -> databaseId = w.str();
                case "instanceId" -> instanceId = w.str();
                case "projectId" -> projectId = w.str();
                case "proxyHost" -> proxyHost = w.str();
                case "proxyPort" -> proxyPort = w.lng();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PSpannerSpec(w.need(databaseId, "databaseId"), w.need(instanceId, "instanceId"),
                w.need(projectId, "projectId"), proxyHost, proxyPort, pos);
    }

    /** The redshift extension's wire carries no {@code sourceInformation}. */
    private static Protocol.PDatasourceSpec redshift(Fields w) {
        String clusterId = null;
        String databaseName = null;
        String endpointUrl = null;
        String host = null;
        Long port = null;
        String region = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "clusterID" -> clusterId = w.str();
                case "databaseName" -> databaseName = w.str();
                case "endpointURL" -> endpointUrl = w.str();
                case "host" -> host = w.str();
                case "port" -> port = w.lng();
                case "region" -> region = w.str();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PRedshiftSpec(w.need(clusterId, "clusterID"), w.need(databaseName, "databaseName"),
                endpointUrl, w.need(host, "host"), w.need(port, "port"), w.need(region, "region"), null);
    }

    private static Protocol.PDatasourceSpec athena(Fields w) {
        String endpoint = null;
        String catalog = null;
        String database = null;
        String outputLocation = null;
        String region = null;
        String workGroup = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "athenaEndpoint" -> endpoint = w.str();
                case "catalog" -> catalog = w.str();
                case "database" -> database = w.str();
                case "outputLocation" -> outputLocation = w.str();
                case "region" -> region = w.str();
                case "workGroup" -> workGroup = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PAthenaSpec(endpoint, catalog, database, outputLocation, w.need(region, "region"),
                workGroup, pos);
    }

    private static Protocol.PDatasourceSpec aurora(Fields w) {
        String pattern = null;
        String host = null;
        String name = null;
        Long port = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "clusterInstanceHostPattern" -> pattern = w.str();
                case "host" -> host = w.str();
                case "name" -> name = w.str();
                case "port" -> port = w.lng();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PAuroraSpec(pattern, w.need(host, "host"), w.need(name, "name"), w.need(port, "port"),
                pos);
    }

    private static Protocol.PDatasourceSpec globalAurora(Fields w) {
        List<String> patterns = null;
        String host = null;
        String name = null;
        Long port = null;
        String region = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "globalClusterInstanceHostPatterns" -> patterns = w.strings();
                case "host" -> host = w.str();
                case "name" -> name = w.str();
                case "port" -> port = w.lng();
                case "region" -> region = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PGlobalAuroraSpec(w.need(patterns, "globalClusterInstanceHostPatterns"),
                w.need(host, "host"), w.need(name, "name"), w.need(port, "port"), w.need(region, "region"), pos);
    }

    private static Protocol.PDatasourceSpec memSql(Fields w) {
        String database = null;
        String host = null;
        Long port = null;
        Boolean useSsl = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "databaseName" -> database = w.str();
                case "host" -> host = w.str();
                case "port" -> port = w.lng();
                case "useSsl" -> useSsl = w.bool();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PMemSqlSpec(database, w.need(host, "host"), w.need(port, "port"), useSsl, pos);
    }

    private static Protocol.PDatasourceSpec oracle(Fields w) {
        String host = null;
        Long port = null;
        String serviceName = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "host" -> host = w.str();
                case "port" -> port = w.lng();
                case "serviceName" -> serviceName = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.POracleSpec(w.need(host, "host"), w.need(port, "port"), serviceName, pos);
    }

    private static Protocol.PDatasourceSpec trino(Fields w) {
        String catalog = null;
        String clientTags = null;
        String host = null;
        Long port = null;
        String schema = null;
        Protocol.PTrinoSsl ssl = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "catalog" -> catalog = w.str();
                case "clientTags" -> clientTags = w.str();
                case "host" -> host = w.str();
                case "port" -> port = w.lng();
                case "schema" -> schema = w.str();
                case "sslSpecification" -> ssl = w.obj(DatasourceReader::trinoSsl);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PTrinoSpec(catalog, clientTags, w.need(host, "host"), w.need(port, "port"), schema, ssl,
                pos);
    }

    private static Protocol.PTrinoSsl trinoSsl(Fields s) {
        Boolean ssl = null;
        String pathReference = null;
        String passwordReference = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "ssl" -> ssl = s.bool();
                case "trustStorePathVaultReference" -> pathReference = s.str();
                case "trustStorePasswordVaultReference" -> passwordReference = s.str();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PTrinoSsl(s.need(ssl, "ssl"), pathReference, passwordReference);
    }

    private static Protocol.PDatasourceSpec databricks(Fields w) {
        String hostname = null;
        String httpPath = null;
        String port = null;
        String protocol = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "hostname" -> hostname = w.str();
                case "httpPath" -> httpPath = w.str();
                case "port" -> port = w.str();
                case "protocol" -> protocol = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDatabricksSpec(w.need(hostname, "hostname"), w.need(httpPath, "httpPath"),
                w.need(port, "port"), w.need(protocol, "protocol"), pos);
    }

    private static Protocol.PDatasourceSpec bigQuery(Fields w) {
        String dataset = null;
        String projectId = null;
        String proxyHost = null;
        String proxyPort = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "defaultDataset" -> dataset = w.str();
                case "projectId" -> projectId = w.str();
                case "proxyHost" -> proxyHost = w.str();
                case "proxyPort" -> proxyPort = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PBigQuerySpec(w.need(dataset, "defaultDataset"), w.need(projectId, "projectId"), proxyHost,
                proxyPort, pos);
    }
}
