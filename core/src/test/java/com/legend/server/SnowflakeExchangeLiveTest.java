// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testing.SnowflakeExchange;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.EncryptedPrivateKeyInfo;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code SnowflakeExchangeTest}'s way on the Snowflake account whose properties file the run names: alice opens a page in
 * Firefox, her Kerberos ticket gets it a token, and the page lands a file with it. In a schema of the test's own, dropped
 * after. By hand and with the label run-cloud: a run needs the account and costs money.
 */
class SnowflakeExchangeLiveTest {

    /** The test user's key, as its file has it: sealed by a phrase. */
    private static RSAPrivateCrtKey key(Properties account) throws Exception {
        String pem = Files.readString(Path.of(account.getProperty("snowflake.property.private_key_file")));
        EncryptedPrivateKeyInfo sealed = new EncryptedPrivateKeyInfo(
                Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", "")));
        String how = sealed.getAlgParameters().toString();
        SecretKey phrase = SecretKeyFactory.getInstance(how).generateSecret(new PBEKeySpec(
                account.getProperty("snowflake.property.private_key_file_pwd").toCharArray()));
        Cipher open = Cipher.getInstance(how);
        open.init(Cipher.DECRYPT_MODE, phrase, sealed.getAlgParameters());
        return (RSAPrivateCrtKey) KeyFactory.getInstance("RSA").generatePrivate(sealed.getKeySpec(open));
    }

    @Test
    void aPersonsTicketLandsAFileOnSnowflake() throws Exception {
        Properties p = TestBackends.cloudAccounts();
        Matcher address = Pattern.compile("//([^.]+)\\.([^.]+)\\.([^.]+)\\.snowflakecomputing\\.com/.*[?&]role=([^&]+)").matcher(
                p.getProperty("snowflake.url"));
        assertTrue(address.find(), "the account's address says its region, its cloud and a role");
        String own = "LITE_EXCHANGE_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        Fixture account = Fixture.on(TestBackends.of(DatabaseType.Snowflake).openSession());
        account.execute("CREATE SCHEMA " + own);
        try (TicketToSnowflake way = new TicketToSnowflake(Path.of(System.getenv("TEST_TMPDIR")),
                new SnowflakeExchange.TestUser(address.group(1), p.getProperty("snowflake.property.user"), key(p)))) {
            account.execute("CREATE STAGE " + own + ".LANDING");
            account.execute("COPY INTO '@" + own + ".LANDING/trades.csv' FROM (SELECT column1 AS ID, column2 AS QTY FROM VALUES"
                    + " ('a', 10), ('b', 5), ('c', 1)) FILE_FORMAT = (TYPE = CSV COMPRESSION = NONE) SINGLE = TRUE HEADER = TRUE");
            // by the machine's own way out to the network, if it has one
            try (Firefox hers = way.browser(way.company.atTheirMachine("alice"), 5)) {
                hers.open(way.page("localhost"));
                String answer = way.land(hers, null, String.format(Locale.ROOT, "name: '%s'; account: '%s'; warehouse: '%s';"
                        + " region: '%s'; cloudType: '%s'; role: '%s';", p.getProperty("snowflake.database"), address.group(1),
                        p.getProperty("snowflake.warehouse"), address.group(2), address.group(3), address.group(4)), own);
                assertTrue(answer.contains("\"rows\":[[\"TRADE\",1,false,3,3,0,0]]"), answer);
            }
            assertEquals(List.of("alice@LITE.TEST"), way.exchange.given());
            assertEquals(List.of(List.of("3")), account.texts("SELECT COUNT(*) FROM " + own + ".TRADE"));
        } finally {
            account.execute("DROP SCHEMA " + own);
        }
    }
}
