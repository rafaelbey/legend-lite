// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.TestBackend;
import com.legend.testing.Lean;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The pricing projects' tables hold contracts, the trades in them, and markets: a past valuation reads each trade as it
 *  was, a lost row is found, and the classes read every column back. Nothing is valued. */
class PricingTablesTest extends AbstractDatabaseTest {

    /** Each table's name, its header and its rows, in the seed's CSV. A trade's name says what happened to it. */
    private static final String SEED = """
            default
            CB_BOOK
            BOOK_ID,CODE,NAME,BASE_CURRENCY,LEGAL_ENTITY_ID,IS_ACTIVE,OPEN_DATE
            LONDON,LDN,London rates,EUR,LONDON,1,2020-01-01
            PARIS,PAR,Paris rates,EUR,PARIS,1,2020-01-01
            -
            default
            CP_LEGAL_ENTITY
            ENTITY_ID,LEGAL_NAME
            CLIENT,The client
            LONDON,The London bank
            PARIS,The Paris bank
            -
            default
            TC_COUNTERPARTY
            COUNTERPARTY_ID,SHORT_NAME,COUNTERPARTY_TYPE,IS_CLEARING_ELIGIBLE,IS_ACTIVE,ENTITY_ID
            CLIENT,Client,CLIENT,1,1,CLIENT
            -
            default
            CI_INSTRUMENT
            INSTRUMENT_ID,NAME
            BOND,A bond
            FRA,A forward rate agreement
            SWAP 3.0,A swap at 3
            SWAP 3.5,A swap at 3.5
            -
            default
            TC_TRADE
            TRADE_ID,TRADE_VERSION,SIDE,STATUS,QUANTITY,PRICE,NOTIONAL,CURRENCY,TRADE_DATE,EXECUTION_TIME,CAPTURE_TIME,IS_BLOCK,IS_CANCELLED,INSTRUMENT_ID
            A DAY LEFT OUT,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            AMENDED THE SAME DAY,2,BUY,AMENDED,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.5
            AMENDED,2,BUY,AMENDED,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.5
            BOOKED LATE,1,BUY,NEW,1,0,0,EUR,2026-12-04,2026-12-04 09:00:00,2026-12-07 08:00:00,0,0,SWAP 3.0
            BOUGHT THEN ENDED,2,BUY,AMENDED,1,0,0,EUR,2026-12-09,2026-12-09 09:00:00,2026-12-09 15:00:00,0,0,SWAP 3.0
            CANCELLED,2,BUY,CANCELLED,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,1,SWAP 3.0
            CLOSED AND NOT PUT BACK,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            DATED TOO LATE THEN PUT RIGHT,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            DONE IN TOKYO,1,BUY,NEW,1,0,0,EUR,2026-12-22,2026-12-22 09:00:00,2026-12-22 01:00:00,0,0,SWAP 3.0
            DONE ON THE 14TH,1,BUY,NEW,1,0,0,EUR,2026-12-14,2026-12-14 09:00:00,2026-12-14 09:00:00,0,0,SWAP 3.0
            ENDED FOR A FEE,2,BUY,AMENDED,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            ENDED THEN MOVED,3,BUY,AMENDED,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            FEE LOST,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            FEE NOT COUNTED,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            FIRST DAYS MISSING,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            FIRST DAYS NOT PUT BACK,2,BUY,AMENDED,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.5
            HOLDS A BOND,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,BOND
            IN FORCE TWICE,2,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.5
            ITS CLEARED TWIN,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            MOVED,2,BUY,AMENDED,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            NO ROWS BOOKED LATE,1,BUY,NEW,1,0,0,EUR,2026-12-04,2026-12-04 09:00:00,2026-12-07 08:00:00,0,0,SWAP 3.0
            NO ROWS DONE ON THE 14TH,1,BUY,NEW,1,0,0,EUR,2026-12-14,2026-12-14 09:00:00,2026-12-14 09:00:00,0,0,SWAP 3.0
            NO ROWS,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            SOLD SHORT,1,SS,NEW,3,101.5,304.5,EUR,2027-01-04,2027-01-04 09:00:00,2027-01-04 09:00:00,0,0,BOND
            UNKNOWN BOOK,1,BUY,NEW,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.0
            WRONG BOOK,4,BUY,AMENDED,1,0,0,EUR,2026-12-01,2026-12-01 09:00:00,2026-12-01 09:00:00,0,0,SWAP 3.5
            WRONG DATE,1,BUY,NEW,1,0,0,EUR,2026-12-03,2026-12-03 09:00:00,2026-12-03 09:00:00,0,0,SWAP 3.0
            -
            default
            TC_TRADE_VERSION
            TRADE_ID,FROM_Z,THRU_Z,IN_Z,OUT_Z,VERSION_NUMBER,VERSION_STATUS,INSTRUMENT_ID,SIDE,VERSION_QUANTITY,VERSION_PRICE,PAYMENT_COUNT,BOOK_ID,COUNTERPARTY_ID,SIDE_LETTER_CSA,CHANGED_BY
            A DAY LEFT OUT,2026-12-01,2026-12-10,2026-12-01 09:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            AMENDED THE SAME DAY,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-01 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            AMENDED THE SAME DAY,2026-12-01,9999-12-31,2026-12-01 15:00:00,9999-12-31 00:00:00,2,AMENDED,SWAP 3.5,BUY,1,0,0,LONDON,CLIENT,,feed
            AMENDED,2026-12-01,2026-12-10,2026-12-10 15:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            AMENDED,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-10 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            AMENDED,2026-12-10,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,2,AMENDED,SWAP 3.5,BUY,1,0,0,LONDON,CLIENT,,feed
            BOOKED LATE,2026-12-04,9999-12-31,2026-12-07 08:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            BOUGHT THEN ENDED,2026-12-09,2026-12-10,2026-12-10 15:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,1,LONDON,CLIENT,,feed
            BOUGHT THEN ENDED,2026-12-09,9999-12-31,2026-12-09 15:00:00,2026-12-10 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,1,LONDON,CLIENT,,feed
            BOUGHT THEN ENDED,2026-12-10,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,2,AMENDED,SWAP 3.0,BUY,0,0,2,LONDON,CLIENT,,feed
            CANCELLED,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-10 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            CANCELLED,2026-12-01,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,2,X,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            CLOSED AND NOT PUT BACK,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-10 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            DATED TOO LATE THEN PUT RIGHT,2026-12-01,9999-12-31,2026-12-07 10:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            DATED TOO LATE THEN PUT RIGHT,2026-12-05,9999-12-31,2026-12-01 09:00:00,2026-12-07 10:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            DONE IN TOKYO,2026-12-22,9999-12-31,2026-12-22 01:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            DONE ON THE 14TH,2026-12-14,9999-12-31,2026-12-14 09:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            ENDED FOR A FEE,2026-12-01,2026-12-10,2026-12-10 15:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            ENDED FOR A FEE,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-10 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            ENDED FOR A FEE,2026-12-10,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,2,AMENDED,SWAP 3.0,BUY,0,0,1,LONDON,CLIENT,,feed
            ENDED THEN MOVED,2026-12-01,2026-12-09,2026-12-09 15:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            ENDED THEN MOVED,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-09 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            ENDED THEN MOVED,2026-12-09,2026-12-10,2026-12-10 15:00:00,9999-12-31 00:00:00,2,AMENDED,SWAP 3.0,BUY,0,0,1,LONDON,CLIENT,,feed
            ENDED THEN MOVED,2026-12-09,9999-12-31,2026-12-09 15:00:00,2026-12-10 15:00:00,2,AMENDED,SWAP 3.0,BUY,0,0,1,LONDON,CLIENT,,feed
            ENDED THEN MOVED,2026-12-10,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,3,AMENDED,SWAP 3.0,BUY,0,0,1,PARIS,CLIENT,,feed
            FEE LOST,2026-12-01,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,0,0,1,LONDON,CLIENT,,feed
            FEE NOT COUNTED,2026-12-01,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,0,0,0,PARIS,CLIENT,,feed
            FIRST DAYS MISSING,2026-12-05,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            FIRST DAYS NOT PUT BACK,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-10 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            FIRST DAYS NOT PUT BACK,2026-12-10,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,2,AMENDED,SWAP 3.5,BUY,1,0,0,LONDON,CLIENT,,feed
            HOLDS A BOND,2026-12-01,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,1,NEW,BOND,BUY,1,0,0,LONDON,CLIENT,,feed
            IN FORCE TWICE,2026-12-01,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            IN FORCE TWICE,2026-12-02,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,2,NEW,SWAP 3.5,BUY,1,0,0,LONDON,CLIENT,,feed
            ITS CLEARED TWIN,2026-12-01,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            MOVED,2026-12-01,2026-12-10,2026-12-10 15:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            MOVED,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-10 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            MOVED,2026-12-10,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,2,AMENDED,SWAP 3.0,BUY,1,0,0,PARIS,CLIENT,,feed
            SOLD SHORT,2027-01-04,9999-12-31,2027-01-04 09:30:00,9999-12-31 00:00:00,7,VERIFIED,BOND,SS,3.25,101.5,2,PARIS,CLIENT,GBP_SONIA,M. Smith
            UNKNOWN BOOK,2026-12-01,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,ROME,CLIENT,,feed
            WRONG BOOK,2026-12-01,2026-12-10,2026-12-10 15:00:00,2026-12-14 10:00:00,1,NEW,SWAP 3.0,BUY,1,0,1,LONDON,CLIENT,,feed
            WRONG BOOK,2026-12-01,2026-12-10,2026-12-14 10:00:00,9999-12-31 00:00:00,3,AMENDED,SWAP 3.0,BUY,1,0,1,PARIS,CLIENT,,feed
            WRONG BOOK,2026-12-01,9999-12-31,2026-12-01 09:00:00,2026-12-10 15:00:00,1,NEW,SWAP 3.0,BUY,1,0,1,LONDON,CLIENT,,feed
            WRONG BOOK,2026-12-10,9999-12-31,2026-12-10 15:00:00,2026-12-14 10:00:00,2,AMENDED,SWAP 3.5,BUY,1,0,1,LONDON,CLIENT,,feed
            WRONG BOOK,2026-12-10,9999-12-31,2026-12-14 10:00:00,9999-12-31 00:00:00,4,AMENDED,SWAP 3.5,BUY,1,0,1,PARIS,CLIENT,,feed
            WRONG DATE,2026-12-01,9999-12-31,2026-12-03 09:00:00,2026-12-07 10:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            WRONG DATE,2026-12-03,9999-12-31,2026-12-07 10:00:00,9999-12-31 00:00:00,1,NEW,SWAP 3.0,BUY,1,0,0,LONDON,CLIENT,,feed
            -
            default
            TC_TRADE_PAYMENT
            TRADE_ID,PAYMENT_ID,FROM_Z,THRU_Z,IN_Z,OUT_Z,CCY,AMOUNT,PAY_DATE
            BOUGHT THEN ENDED,FEE,2026-12-10,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,EUR,400100,2026-12-14
            BOUGHT THEN ENDED,PRICE,2026-12-09,9999-12-31,2026-12-09 15:00:00,9999-12-31 00:00:00,EUR,-400000,2026-12-11
            ENDED FOR A FEE,FEE,2026-12-10,9999-12-31,2026-12-10 15:00:00,9999-12-31 00:00:00,EUR,-25000,2026-12-14
            ENDED THEN MOVED,FEE,2026-12-09,9999-12-31,2026-12-09 15:00:00,9999-12-31 00:00:00,EUR,232396,2026-12-14
            FEE NOT COUNTED,FEE,2026-12-01,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,EUR,232396,2026-12-31
            SOLD SHORT,PRICE,2027-01-04,9999-12-31,2027-01-04 09:30:00,9999-12-31 00:00:00,GBP,329.875,2027-01-06
            WRONG BOOK,PRICE,2026-12-01,9999-12-31,2026-12-01 09:00:00,9999-12-31 00:00:00,EUR,-25000,2026-12-08
            -
            default
            TC_ENTITY_CSA
            BOOKING_ENTITY_ID,COUNTERPARTY_ENTITY_ID,FROM_Z,THRU_Z,IN_Z,OUT_Z,CSA
            LONDON,CLIENT,2020-01-01,2026-12-01,2026-12-10 09:00:00,9999-12-31 00:00:00,EUR_ESTR
            LONDON,CLIENT,2020-01-01,9999-12-31,2020-01-01 09:00:00,2026-12-10 09:00:00,EUR_ESTR
            LONDON,CLIENT,2026-12-01,9999-12-31,2026-12-10 09:00:00,9999-12-31 00:00:00,USD_SOFR
            PARIS,CLIENT,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,EUR_ESTR
            -
            default
            PR_TERMS
            INSTRUMENT_ID,FROM_Z,THRU_Z,IN_Z,OUT_Z,TERMS_VERSION,ROW_COUNT,HAS_OTHER_TERMS
            A ROW LOST,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,1,2,0
            BOND,2020-01-01,9999-12-31,2020-01-01 09:00:00,2026-12-11 10:00:00,1,2,0
            BOND,2020-01-01,9999-12-31,2026-12-11 10:00:00,9999-12-31 00:00:00,2,2,0
            BOOKED CASHFLOWS,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,1,1,0
            DEPOSIT,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,1,3,0
            EVERY TERM,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,1,1,1
            FRA,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,1,1,0
            OIS,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,1,2,0
            SWAP 3.0,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,1,2,0
            SWAP 3.5,2020-01-01,9999-12-31,2020-01-01 09:00:00,9999-12-31 00:00:00,1,2,0
            -
            default
            PR_PAYOUT
            INSTRUMENT_ID,TERMS_VERSION,PAYOUT_ID,PAYOUT_KIND,DIRECTION
            A ROW LOST,1,FIXED,RATE,-1
            BOND,1,COUPONS,RATE,1
            BOND,1,PRINCIPAL,AMOUNT,1
            BOND,2,COUPONS,RATE,1
            BOND,2,PRINCIPAL,AMOUNT,1
            DEPOSIT,1,INTEREST,RATE,1
            DEPOSIT,1,PAID BACK,AMOUNT,1
            DEPOSIT,1,PAID OUT,AMOUNT,-1
            EVERY TERM,1,LEG,RATE,1
            FRA,1,FRA,RATE,1
            OIS,1,FIXED,RATE,-1
            OIS,1,FLOAT,RATE,1
            SWAP 3.0,1,FIXED,RATE,-1
            SWAP 3.0,1,FLOAT,RATE,1
            SWAP 3.5,1,FIXED,RATE,-1
            SWAP 3.5,1,FLOAT,RATE,1
            -
            default
            PR_RATE_PAYOUT
            INSTRUMENT_ID,TERMS_VERSION,PAYOUT_ID,CCY,NOTIONAL,START_DATE,FIRST_REGULAR_DATE,LAST_REGULAR_DATE,END_DATE,FREQUENCY_UNIT,FREQUENCY_LENGTH,ROLL_RULE,ROLL_DAY,CALENDAR_ID,BUSINESS_DAY_CONVENTION,START_DATE_CONVENTION,END_DATE_CONVENTION,PAYMENT_TIMING,PAYMENT_CALENDAR_ID,PAYMENT_CONVENTION,PAYMENT_LAG_DAYS,DAY_COUNT,FIXED_RATE,RATE_INDEX,SPREAD,FIXING_OFFSET_DAYS,STUB_RATE,OVERNIGHT_METHOD,LOOKBACK_DAYS,IS_OBSERVATION_SHIFT,LOCKOUT_DAYS
            A ROW LOST,1,FIXED,EUR,10000000,2026-12-03,2026-12-03,2036-12-03,2036-12-03,MONTH,12,DAY,3,TARGET,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_END,TARGET,MODIFIED_FOLLOWING,0,THIRTY_360,0.03,,,,,,,,
            BOND,1,COUPONS,EUR,1000000,2026-06-15,2027-02-15,2031-02-15,2031-02-15,MONTH,12,DAY,15,TARGET,UNADJUSTED,UNADJUSTED,UNADJUSTED,PERIOD_END,TARGET,FOLLOWING,0,ACT_360,0.025,,,,,,,,
            BOND,2,COUPONS,EUR,1000000,2026-06-15,2027-02-15,2031-02-15,2031-02-15,MONTH,12,DAY,15,TARGET,UNADJUSTED,UNADJUSTED,UNADJUSTED,PERIOD_END,TARGET,FOLLOWING,0,THIRTY_E_360,0.025,,,,,,,,
            DEPOSIT,1,INTEREST,EUR,10000000,2026-12-03,2026-12-03,2027-06-03,2027-06-03,TERM,,NONE,,TARGET,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_END,TARGET,MODIFIED_FOLLOWING,0,ACT_360,0.022,,,,,,,,
            EVERY TERM,1,LEG,GBP,1234567,2026-01-05,2026-02-06,2026-11-07,2026-12-08,WEEK,2,IMM,9,JOINT,PRECEDING,UNADJUSTED,FOLLOWING,PERIOD_START_DISCOUNTED_AFMA,TARGET,MODIFIED_PRECEDING,3,THIRTY_E_360_ISDA,0.031,USD-SOFR,0.0042,4,INTERPOLATED,COMPOUNDED_WITH_SPREAD,5,1,6
            FRA,1,FRA,EUR,10000000,2027-03-03,2027-03-03,2027-06-03,2027-06-03,TERM,,NONE,,TARGET,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_START_DISCOUNTED,TARGET,MODIFIED_FOLLOWING,0,ACT_360,0.023,EUR-EURIBOR-3M,,2,,,,,
            OIS,1,FIXED,USD,10000000,2026-12-03,2026-12-03,2031-12-03,2031-12-03,MONTH,12,DAY,3,NEW YORK,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_END,NEW YORK,FOLLOWING,2,ACT_360,0.036,,,,,,,,
            OIS,1,FLOAT,USD,10000000,2026-12-03,2026-12-03,2031-12-03,2031-12-03,MONTH,12,DAY,3,NEW YORK,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_END,NEW YORK,FOLLOWING,2,ACT_360,,USD-SOFR,0,,,COMPOUNDED,0,0,0
            SWAP 3.0,1,FIXED,EUR,10000000,2026-12-03,2026-12-03,2036-12-03,2036-12-03,MONTH,12,DAY,3,TARGET,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_END,TARGET,MODIFIED_FOLLOWING,0,THIRTY_360,0.03,,,,,,,,
            SWAP 3.0,1,FLOAT,EUR,10000000,2026-12-03,2026-12-03,2036-12-03,2036-12-03,MONTH,3,DAY,3,TARGET,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_END,TARGET,MODIFIED_FOLLOWING,0,ACT_360,,EUR-EURIBOR-3M,0,2,,,,,
            SWAP 3.5,1,FIXED,EUR,10000000,2026-12-03,2026-12-03,2036-12-03,2036-12-03,MONTH,12,DAY,3,TARGET,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_END,TARGET,MODIFIED_FOLLOWING,0,THIRTY_360,0.035,,,,,,,,
            SWAP 3.5,1,FLOAT,EUR,10000000,2026-12-03,2026-12-03,2036-12-03,2036-12-03,MONTH,3,DAY,3,TARGET,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,MODIFIED_FOLLOWING,PERIOD_END,TARGET,MODIFIED_FOLLOWING,0,ACT_360,,EUR-EURIBOR-3M,0,2,,,,,
            -
            default
            PR_AMOUNT_PAYOUT
            INSTRUMENT_ID,TERMS_VERSION,PAYOUT_ID,CCY,AMOUNT,PAY_DATE,PAYMENT_CALENDAR_ID,BUSINESS_DAY_CONVENTION
            BOND,1,PRINCIPAL,EUR,1000000,2031-02-15,TARGET,FOLLOWING
            BOND,2,PRINCIPAL,EUR,1000000,2031-02-15,TARGET,FOLLOWING
            DEPOSIT,1,PAID BACK,EUR,10000000,2027-06-03,TARGET,MODIFIED_FOLLOWING
            DEPOSIT,1,PAID OUT,EUR,10000000,2026-12-03,TARGET,FOLLOWING
            -
            default
            PR_CASHFLOW
            INSTRUMENT_ID,TERMS_VERSION,LEG_ID,CF_IDX,CCY,COUPON_TYPE,RATE_INDEX,ACCRUAL_START_DATE,ACCRUAL_END_DATE,FIXING_DATE,OBS_START_DATE,OBS_END_DATE,PAY_DATE,DCF,OBS_DCF,NOTIONAL,FIXED_RATE,SPREAD,PAY_RECEIVE
            BOOKED CASHFLOWS,1,FLOAT,2,EUR,TERM_INDEX,EUR-EURIBOR-3M,2026-12-23,2027-03-23,2026-12-21,2026-12-24,2027-03-24,2027-03-25,0.25,0.26,5000000,0.01,0.002,-1
            -
            default
            PR_JOINT_CALENDAR
            CALENDAR_ID,JOINED_CALENDAR_ID
            JOINT,TARGET
            -
            default
            PR_CALENDAR_DAY
            CALENDAR_ID,CALENDAR_DATE,IS_BUSINESS_DAY,BUSINESS_DAY_NUMBER,FOLLOWING_DATE,MODIFIED_FOLLOWING_DATE,PRECEDING_DATE,MODIFIED_PRECEDING_DATE,MONTH_END_BUSINESS_DATE
            TARGET,2027-01-30,0,21,2027-02-01,2027-01-29,2027-01-29,2027-01-29,2027-01-29
            TARGET,2027-05-01,0,84,2027-05-03,2027-05-03,2027-04-30,2027-05-03,2027-05-31
            TARGET,2027-05-15,0,94,2027-05-17,2027-05-17,2027-05-14,2027-05-14,2027-05-31
            -
            default
            CC_CALENDAR
            CALENDAR_ID,CALENDAR_NAME,FINANCIAL_CENTRE,COUNTRY_CODE,TIME_ZONE,WEEKEND_DAYS
            TARGET,Euro area,Frankfurt,EU,Europe/Berlin,SAT-SUN
            -
            default
            MD_MARKET
            MARKET_ID,MARKET_DATE
            2 DEC,2026-12-02
            4 DEC,2026-12-04
            10 DEC NOON,2026-12-10
            10 DEC CLOSE,2026-12-10
            21 DEC,2026-12-21
            -
            default
            MD_RATE_INDEX
            RATE_INDEX,CCY,INDEX_KIND,TENOR_LENGTH,TENOR_UNIT,DAY_COUNT,BUSINESS_DAY_CONVENTION,IS_END_OF_MONTH,FIXING_CALENDAR_ID,FIXING_OFFSET_DAYS
            AN INDEX,GBP,TERM,6,WEEK,THIRTY_E_360_ISDA,PRECEDING,0,JOINT,1
            EUR-EURIBOR-3M,EUR,TERM,3,MONTH,ACT_360,MODIFIED_FOLLOWING,1,TARGET,2
            USD-SOFR,USD,OVERNIGHT,,,ACT_360,FOLLOWING,0,NEW YORK,0
            -
            default
            MD_FIXING
            RATE_INDEX,FIXING_DATE,RECEIVED_AT,FIXING_RATE
            EUR-EURIBOR-3M,2026-12-10,2026-12-10 10:00:00,0.0205
            EUR-EURIBOR-3M,2026-12-10,2026-12-10 14:00:00,0.0206
            -
            default
            MD_CURVE
            MODEL_ID,CURVE_ID,CCY,KNOT_VALUE_KIND,INTERP_METHOD,EXTRAP_METHOD
            MODEL,EUR_3M,EUR,ZERO_RATE,LINEAR_ZERO,FLAT_ZERO
            MODEL,EUR_3M_EUREX,EUR,ZERO_RATE,LINEAR_ZERO,FLAT_ZERO
            MODEL,EUR_OIS,EUR,DISCOUNT_FACTOR,LOG_LINEAR_DF,FLAT_FORWARD
            -
            default
            MD_CURVE_KNOT
            MODEL_ID,MARKET_ID,CURVE_ID,LAYER_ID,PILLAR,KNOT_DATE,KNOT_VALUE
            MODEL,10 DEC CLOSE,EUR_3M,BASE,10Y,2036-12-10,0.0274123456789
            MODEL,10 DEC CLOSE,EUR_3M,BASE,1Y,2027-12-10,0.0216
            MODEL,21 DEC,EUR_3M,BASE,10Y,2036-12-21,0.0275
            MODEL,21 DEC,EUR_3M,BASE,1Y,2027-12-21,0.0217
            MODEL,21 DEC,EUR_3M,BASE,4Y,2030-12-21,0.0241
            -
            default
            MD_DISCOUNT_BINDING
            MODEL_ID,CCY,CSA,DISCOUNT_CURVE_ID
            MODEL,EUR,EUR_ESTR,EUR_OIS
            -
            default
            MD_INDEX_BINDING
            MODEL_ID,CSA,RATE_INDEX,PROJ_CURVE_ID
            MODEL,EUREX,EUR-EURIBOR-3M,EUR_3M_EUREX
            MODEL,EUR_ESTR,EUR-EURIBOR-3M,EUR_3M
            -
            default
            RSK_RISK_FACTOR
            FACTOR_ID,FACTOR_TYPE,FACTOR_NAME,CURVE_NAME
            EURUSD,FX,Euro in dollars,
            RATES,RATES,Euribor zero rates,EUR_3M
            -
            default
            RSK_STRESS_SCENARIO
            SCENARIO_ID,SCENARIO_NAME,SCENARIO_TYPE,SEVERITY,REFERENCE_PERIOD,HORIZON_DAYS,IS_REGULATORY,OWNER_TEAM,APPROVED_ON
            BASE,No shock,HYPOTHETICAL,,,,0,,
            CRISIS,Rates up and the euro down,HISTORICAL,4,Autumn 2008,10,1,Market risk,2026-01-15
            STEEPER,The long end up,HYPOTHETICAL,,,,0,,
            -
            default
            RSK_SCENARIO_SET
            SCENARIO_SET_ID,SET_NAME,BASE_SCENARIO_ID
            DAILY,Run every day,BASE
            -
            default
            RSK_SCENARIO_SET_MEMBER
            SCENARIO_SET_ID,SCENARIO_ID
            DAILY,BASE
            DAILY,CRISIS
            DAILY,STEEPER
            -
            default
            RSK_SCENARIO_SHOCK
            SCENARIO_ID,FACTOR_ID,PILLAR,SHOCK_TYPE,SHOCK_VALUE,SHOCK_UNIT
            CRISIS,EURUSD,ALL,RELATIVE,-5,PCT
            CRISIS,RATES,ALL,ABSOLUTE,100,BP
            STEEPER,RATES,10Y,ABSOLUTE,25,BP
            -
            default
            RSK_VALUATION
            VALUATION_ID,MARKET_ID,VALUATION_TS
            2 DEC RERUN,2 DEC,2026-12-14 12:00:00
            4 DEC,4 DEC,2026-12-04 22:00:00
            4 DEC RERUN,4 DEC,2026-12-14 12:00:00
            10 DEC NOON,10 DEC NOON,2026-12-10 12:00:00
            10 DEC CLOSE,10 DEC CLOSE,2026-12-10 22:00:00
            21 DEC,21 DEC,2026-12-22 04:30:00
            """;

    /** What each valuation reads of each trade: its contract and the version of its terms, its quantity, its book, its CSA,
     *  and the sum of its payments still to come. */
    private static final String READ = """
            10 DEC CLOSE|AMENDED THE SAME DAY|SWAP 3.5|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC CLOSE|AMENDED|SWAP 3.5|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC CLOSE|BOOKED LATE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC CLOSE|BOUGHT THEN ENDED|SWAP 3.0|1|0.0|LONDON|USD_SOFR|100.0
            10 DEC CLOSE|DATED TOO LATE THEN PUT RIGHT|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC CLOSE|ENDED FOR A FEE|SWAP 3.0|1|0.0|LONDON|USD_SOFR|-25000.0
            10 DEC CLOSE|ENDED THEN MOVED|SWAP 3.0|1|0.0|PARIS|EUR_ESTR|232396.0
            10 DEC CLOSE|HOLDS A BOND|BOND|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC CLOSE|ITS CLEARED TWIN|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC CLOSE|MOVED|SWAP 3.0|1|1.0|PARIS|EUR_ESTR|0.0
            10 DEC CLOSE|WRONG BOOK|SWAP 3.5|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC CLOSE|WRONG DATE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|AMENDED THE SAME DAY|SWAP 3.5|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|AMENDED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|BOOKED LATE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|BOUGHT THEN ENDED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|-400000.0
            10 DEC NOON|CANCELLED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|DATED TOO LATE THEN PUT RIGHT|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|ENDED FOR A FEE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|ENDED THEN MOVED|SWAP 3.0|1|0.0|LONDON|USD_SOFR|232396.0
            10 DEC NOON|HOLDS A BOND|BOND|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|ITS CLEARED TWIN|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|MOVED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|WRONG BOOK|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            10 DEC NOON|WRONG DATE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|AMENDED THE SAME DAY|SWAP 3.5|1|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|AMENDED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|DATED TOO LATE THEN PUT RIGHT|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|ENDED FOR A FEE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|ENDED THEN MOVED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|HOLDS A BOND|BOND|2|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|ITS CLEARED TWIN|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|MOVED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            2 DEC RERUN|WRONG BOOK|SWAP 3.0|1|1.0|PARIS|EUR_ESTR|-25000.0
            21 DEC|AMENDED THE SAME DAY|SWAP 3.5|1|1.0|LONDON|USD_SOFR|0.0
            21 DEC|AMENDED|SWAP 3.5|1|1.0|LONDON|USD_SOFR|0.0
            21 DEC|BOOKED LATE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            21 DEC|BOUGHT THEN ENDED|SWAP 3.0|1|0.0|LONDON|USD_SOFR|0.0
            21 DEC|DATED TOO LATE THEN PUT RIGHT|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            21 DEC|DONE ON THE 14TH|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            21 DEC|ENDED FOR A FEE|SWAP 3.0|1|0.0|LONDON|USD_SOFR|0.0
            21 DEC|ENDED THEN MOVED|SWAP 3.0|1|0.0|PARIS|EUR_ESTR|0.0
            21 DEC|HOLDS A BOND|BOND|2|1.0|LONDON|USD_SOFR|0.0
            21 DEC|ITS CLEARED TWIN|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            21 DEC|MOVED|SWAP 3.0|1|1.0|PARIS|EUR_ESTR|0.0
            21 DEC|WRONG BOOK|SWAP 3.5|1|1.0|PARIS|EUR_ESTR|0.0
            21 DEC|WRONG DATE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|AMENDED THE SAME DAY|SWAP 3.5|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|AMENDED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|BOOKED LATE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|DATED TOO LATE THEN PUT RIGHT|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|ENDED FOR A FEE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|ENDED THEN MOVED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|HOLDS A BOND|BOND|2|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|ITS CLEARED TWIN|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|MOVED|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC RERUN|WRONG BOOK|SWAP 3.0|1|1.0|PARIS|EUR_ESTR|-25000.0
            4 DEC RERUN|WRONG DATE|SWAP 3.0|1|1.0|LONDON|USD_SOFR|0.0
            4 DEC|AMENDED THE SAME DAY|SWAP 3.5|1|1.0|LONDON|EUR_ESTR|0.0
            4 DEC|AMENDED|SWAP 3.0|1|1.0|LONDON|EUR_ESTR|0.0
            4 DEC|CANCELLED|SWAP 3.0|1|1.0|LONDON|EUR_ESTR|0.0
            4 DEC|ENDED FOR A FEE|SWAP 3.0|1|1.0|LONDON|EUR_ESTR|0.0
            4 DEC|ENDED THEN MOVED|SWAP 3.0|1|1.0|LONDON|EUR_ESTR|0.0
            4 DEC|HOLDS A BOND|BOND|1|1.0|LONDON|EUR_ESTR|0.0
            4 DEC|ITS CLEARED TWIN|SWAP 3.0|1|1.0|LONDON|EUR_ESTR|0.0
            4 DEC|MOVED|SWAP 3.0|1|1.0|LONDON|EUR_ESTR|0.0
            4 DEC|WRONG BOOK|SWAP 3.0|1|1.0|LONDON|EUR_ESTR|-25000.0
            4 DEC|WRONG DATE|SWAP 3.0|1|1.0|LONDON|EUR_ESTR|0.0
            """;

    private static final Lean.Held MODELS = new Lean.Held();

    private static String model(TestBackend backend) throws Exception {
        StringBuilder model = new StringBuilder();
        for (Path p : Runfile.envList("PRICING_PROJECT_FILES")) {
            model.append(Files.readString(p)).append('\n');
        }
        return model + """
                ###Connection
                RelationalDatabaseConnection pricing::TestConn
                {
                   store: pricing::Store;
                   type: %s;
                   specification: LocalH2 { testDataSetupCSV: '%s'; };
                   auth: DefaultH2;
                }
                ###Runtime
                Runtime pricing::TestRuntime
                {
                   mappings: [ pricing::Mapping ];
                   connections: [ pricing::Store: [ environment: pricing::TestConn ] ];
                }
                """.formatted(backend.type(), SEED.replace("\n", "\\n"));
    }

    /** The answer's rows, sorted, each cell's text joined by a bar; a missing value is written as null. */
    private List<String> rows(String query) throws Exception {
        TestBackend backend = backend();
        try (Sessions.Session c = backend.openSession()) {
            return MODELS.run(model(backend), query, "pricing::TestRuntime", c).rows().stream()
                    .map(r -> r.stream().map(String::valueOf).collect(Collectors.joining("|"))).sorted().toList();
        }
    }

    /** {@code valued}: each valuation, with its market's day. */
    private static final String VALUED = """
            |let valued = #>{risk_core::Store.RSK_VALUATION}#
                ->join(#>{market_data::Store.MD_MARKET}#->rename(~MARKET_ID, ~M), JoinKind.INNER, {v, m|$v.MARKET_ID == $m.M})
                ->select(~[VALUATION_ID, MARKET_DATE, VALUATION_TS]);
            """;

    /** The rows of a dated table that each valuation reads: those of its market's day, as on record at its time. */
    private static String inForce(String table) {
        return "#>{" + table + "}#->join($valued, JoinKind.INNER, {t, v|($t.FROM_Z <= $v.MARKET_DATE)"
                + " && ($t.THRU_Z > $v.MARKET_DATE) && ($t.IN_Z <= $v.VALUATION_TS) && ($t.OUT_Z > $v.VALUATION_TS)})";
    }

    /** The trades each valuation refuses, as the library decides it. */
    private static final String REFUSED = """
            |let every = pricing::markets::runs(#>{risk_core::Store.RSK_VALUATION}#);
            let runs = $every->filter(r|$r.DAY->isNotEmpty())->project(~[RUN: r|$r.RUN, DAY: r|$r.DAY->toOne(), TS: r|$r.TS]);
            let trades = #>{trade_capture::Store.TC_TRADE}#->select(~[TRADE_ID, TRADE_DATE, CAPTURE_TIME]);
            pricing::trades::held($runs, $trades, pricing::trades::payments($runs, $trades->select(~[TRADE_ID])))
              ->filter(t|$t.WHY->isNotEmpty())
              ->join($every->project(~[R: r|$r.RUN, VALUATION_ID: r|$r.VALUATION_ID]), JoinKind.INNER, {t, r|$t.RUN == $r.R})
              ->select(~[TRADE_ID, VALUATION_ID]);""";

    @Test
    void aValuationReadsEachTradeAsItWas() throws Exception {
        List<String> refused = rows(REFUSED);
        assertEquals(READ.lines().toList(), rows(VALUED
                + "let owed = " + inForce("trade_capture::Store.TC_TRADE_PAYMENT") + """
                  ->filter(p|$p.PAY_DATE > $p.MARKET_DATE)
                  ->groupBy(~[VALUATION_ID, TRADE_ID], ~OWED: p|$p.AMOUNT : y|$y->sum())
                  ->rename(~VALUATION_ID, ~OV)->rename(~TRADE_ID, ~OT);
                """
                + "let terms = " + inForce("pricing::Store.PR_TERMS") + """
                  ->project(~[TV: t|$t.VALUATION_ID, TI: t|$t.INSTRUMENT_ID, TERMS: t|$t.TERMS_VERSION]);
                """
                + "let pairs = " + inForce("trade_capture::Store.TC_ENTITY_CSA") + """
                  ->project(~[CV: c|$c.VALUATION_ID, CB: c|$c.BOOKING_ENTITY_ID, CC: c|$c.COUNTERPARTY_ENTITY_ID, CSA: c|$c.CSA]);
                """
                + inForce("trade_capture::Store.TC_TRADE_VERSION") + """
                  ->filter(t|!$t.VERSION_STATUS->in(['X', 'CANCELLED']))
                  ->join($terms, JoinKind.LEFT, {t, p|($t.VALUATION_ID == $p.TV) && ($t.INSTRUMENT_ID == $p.TI)})
                  ->join(#>{core_book::Store.CB_BOOK}#->project(~[B: b|$b.BOOK_ID, BE: b|$b.LEGAL_ENTITY_ID]), JoinKind.LEFT,
                      {t, b|$t.BOOK_ID == $b.B})
                  ->join(#>{trade_capture::Store.TC_COUNTERPARTY}#->project(~[C: c|$c.COUNTERPARTY_ID, CE: c|$c.ENTITY_ID]),
                      JoinKind.LEFT, {t, c|$t.COUNTERPARTY_ID == $c.C})
                  ->join($pairs, JoinKind.LEFT, {t, c|($t.VALUATION_ID == $c.CV) && ($t.BE == $c.CB) && ($t.CE == $c.CC)})
                  ->join($owed, JoinKind.LEFT, {t, o|($t.VALUATION_ID == $o.OV) && ($t.TRADE_ID == $o.OT)})
                  ->project(~[valuation: t|$t.VALUATION_ID, trade: t|$t.TRADE_ID, contract: t|$t.INSTRUMENT_ID, terms: t|$t.TERMS,
                      quantity: t|$t.VERSION_QUANTITY, book: t|$t.BOOK_ID,
                      csa: t|if($t.SIDE_LETTER_CSA->isEmpty(), |$t.CSA, |$t.SIDE_LETTER_CSA), owed: t|$t.OWED->coalesce(0.0)]);""")
                .stream().filter(r -> refused.stream().noneMatch(f -> r.contains("|" + f.split("\\|")[0] + "|"))).toList());
    }

    @Test
    void aTradeWhoseRowsDoNotAddUpIsRefused() throws Exception {
        TreeMap<String, TreeSet<String>> by = new TreeMap<>();
        rows(REFUSED).stream().map(r -> r.split("\\|")).forEach(r -> by.computeIfAbsent(r[0], t -> new TreeSet<>()).add(r[1]));
        String all = "[10 DEC CLOSE, 10 DEC NOON, 2 DEC RERUN, 21 DEC, 4 DEC, 4 DEC RERUN]";
        assertEquals(List.of(
                "A DAY LEFT OUT=[10 DEC CLOSE, 10 DEC NOON, 21 DEC]",
                "CLOSED AND NOT PUT BACK=[10 DEC CLOSE, 2 DEC RERUN, 21 DEC, 4 DEC RERUN]",
                "FEE LOST=" + all,
                "FEE NOT COUNTED=" + all,
                "FIRST DAYS MISSING=[2 DEC RERUN, 4 DEC, 4 DEC RERUN]",
                "FIRST DAYS NOT PUT BACK=[2 DEC RERUN, 4 DEC RERUN]",
                "IN FORCE TWICE=" + all,
                "NO ROWS=" + all,
                "NO ROWS BOOKED LATE=[10 DEC CLOSE, 10 DEC NOON, 21 DEC, 4 DEC RERUN]",
                "NO ROWS DONE ON THE 14TH=[21 DEC]",
                "UNKNOWN BOOK=" + all), by.entrySet().stream().map(String::valueOf).toList());
    }

    @Test
    void aContractIsRefusedForALostRowOrATermTheTablesDoNotHold() throws Exception {
        assertEquals(List.of("A ROW LOST|2|1|false", "EVERY TERM|1|1|true"), rows("""
                |let found = #>{pricing::Store.PR_PAYOUT}#->project(~[I: p|$p.INSTRUMENT_ID, V: p|$p.TERMS_VERSION])
                    ->concatenate(#>{pricing::Store.PR_CASHFLOW}#->project(~[I: c|$c.INSTRUMENT_ID, V: c|$c.TERMS_VERSION]))
                    ->groupBy(~[I, V], ~FOUND: r|$r.I : y|$y->count());
                #>{pricing::Store.PR_TERMS}#
                  ->join($found, JoinKind.LEFT, {t, f|($t.INSTRUMENT_ID == $f.I) && ($t.TERMS_VERSION == $f.V)})
                  ->filter(t|$t.HAS_OTHER_TERMS || ($t.FOUND->coalesce(0) != $t.ROW_COUNT))
                  ->project(~[contract: t|$t.INSTRUMENT_ID, says: t|$t.ROW_COUNT, found: t|$t.FOUND->coalesce(0),
                      other: t|$t.HAS_OTHER_TERMS]);"""));
    }

    @Test
    void aProductIsItsPayouts() throws Exception {
        assertEquals(List.of(
                "BOND|COUPONS|RATE|1|MONTH|0.025|null|null",
                "BOND|PRINCIPAL|AMOUNT|1|null|null|null|1000000.0",
                "DEPOSIT|INTEREST|RATE|1|TERM|0.022|null|null",
                "DEPOSIT|PAID BACK|AMOUNT|1|null|null|null|1.0E7",
                "DEPOSIT|PAID OUT|AMOUNT|-1|null|null|null|1.0E7",
                "FRA|FRA|RATE|1|TERM|0.023|TERM|null",
                "OIS|FIXED|RATE|-1|MONTH|0.036|null|null",
                "OIS|FLOAT|RATE|1|MONTH|null|OVERNIGHT|null",
                "SWAP 3.0|FIXED|RATE|-1|MONTH|0.03|null|null",
                "SWAP 3.0|FLOAT|RATE|1|MONTH|null|TERM|null"), rows("""
                |pricing::PrTerms.all(%2026-12-10T22:00:00, %2026-12-10)
                  ->filter(t|$t.instrumentId->in(['BOND', 'DEPOSIT', 'FRA', 'OIS', 'SWAP 3.0']))
                  ->project(~[contract: t|$t.instrumentId, payout: t|$t.payouts.payoutId, kind: t|$t.payouts.payoutKind,
                      direction: t|$t.payouts.direction, frequency: t|$t.payouts.ratePayout.frequencyUnit,
                      fixed: t|$t.payouts.ratePayout.fixedRate, index: t|$t.payouts.ratePayout.index.indexKind,
                      amount: t|$t.payouts.amountPayout.amount])"""));
    }

    @Test
    void aClassReadsADayAsKnownAtATime() throws Exception {
        String bond = "->filter(t|$t.instrumentId == 'BOND')->project(~[name: t|$t.instrument.name, version: t|$t.termsVersion,"
                + " rows: t|$t.rowCount, other: t|$t.hasOtherTerms, dayCount: t|$t.payouts.ratePayout.dayCount])"
                + "->filter(t|$t.dayCount->isNotEmpty())";
        assertEquals(List.of("A bond|1|2|false|ACT_360"), rows("|pricing::PrTerms.all(%2026-12-10T22:00:00, %2026-12-10)" + bond));
        assertEquals(List.of("A bond|2|2|false|THIRTY_E_360"), rows("|pricing::PrTerms.all(%2026-12-14T12:00:00, %2026-12-10)" + bond));

        String wrongBook = "->filter(v|$v.versionTrade.tradeId == 'WRONG BOOK')->project(~[version: v|$v.versionNumber,"
                + " contract: v|$v.versionInstrument.name, book: v|$v.versionBook.name])";
        assertEquals(List.of("2|A swap at 3.5|London rates"),
                rows("|trade_capture::TradeVersion.all(%2026-12-10T22:00:00, %2026-12-10)" + wrongBook));
        assertEquals(List.of("4|A swap at 3.5|Paris rates"),
                rows("|trade_capture::TradeVersion.all(%2026-12-14T12:00:00, %2026-12-10)" + wrongBook));
        assertEquals(List.of("3|A swap at 3|Paris rates"),
                rows("|trade_capture::TradeVersion.all(%2026-12-14T12:00:00, %2026-12-04)" + wrongBook));

        assertEquals(List.of("0.0|-400000.0", "0.0|400100.0"), rows("""
                |trade_capture::Trade.all()->filter(t|$t.tradeId == 'BOUGHT THEN ENDED')
                  ->project(~[quantity: t|$t.versions(%2026-12-10T22:00:00, %2026-12-10).versionQuantity,
                      amount: t|$t.payments(%2026-12-10T22:00:00, %2026-12-10).paymentAmount])"""));

        String pairs = "->project(~[booking: c|$c.bookingEntity.legalName, counterparty: c|$c.counterpartyEntity.legalName, csa: c|$c.csa])";
        assertEquals(List.of("The London bank|The client|EUR_ESTR", "The Paris bank|The client|EUR_ESTR"),
                rows("|trade_capture::EntityCsa.all(%2026-12-04T22:00:00, %2026-12-04)" + pairs));
        assertEquals(List.of("The London bank|The client|USD_SOFR", "The Paris bank|The client|EUR_ESTR"),
                rows("|trade_capture::EntityCsa.all(%2026-12-14T12:00:00, %2026-12-04)" + pairs));
    }

    @Test
    void aContractABookAndAnEntityNameWhatIsInThem() throws Exception {
        String trades = "(%2026-12-10T22:00:00, %2026-12-10).versionTrade.tradeId])->filter(t|$t.trade->isNotEmpty())";
        assertEquals(List.of("AMENDED", "AMENDED THE SAME DAY", "FIRST DAYS NOT PUT BACK", "IN FORCE TWICE", "WRONG BOOK"), rows("""
                |core_instrument::Instrument.all()->filter(i|$i.instrumentId == 'SWAP 3.5')
                  ->project(~[trade: i|$i.instrumentVersions""" + trades));
        assertEquals(List.of("ENDED THEN MOVED", "FEE NOT COUNTED", "MOVED"), rows("""
                |core_book::Book.all()->filter(b|$b.bookId == 'PARIS')->project(~[trade: b|$b.bookVersions""" + trades));
        assertEquals(List.of("HOLDS A BOND"), rows("""
                |trade_capture::Counterparty.all()->project(~[trade: c|$c.counterpartyVersions""" + trades
                + "->filter(t|$t.trade == 'HOLDS A BOND')"));
        assertEquals(List.of("The London bank|USD_SOFR|null", "The Paris bank|EUR_ESTR|null", "The client|null|EUR_ESTR",
                "The client|null|USD_SOFR"), rows("""
                |core_party::LegalEntity.all()->project(~[entity: e|$e.legalName,
                    books: e|$e.bookingCsas(%2026-12-14T12:00:00, %2026-12-04).csa,
                    faces: e|$e.counterpartyCsas(%2026-12-14T12:00:00, %2026-12-04).csa])"""));
    }

    @Test
    void aShortSaleAndItsPriceReadBackAsThemselves() throws Exception {
        assertEquals(List.of("7|VERIFIED|SELL_SHORT|3.25|101.5|2|GBP_SONIA|M. Smith|A bond|Paris rates|Client|-3.0"), rows("""
                |trade_capture::TradeVersion.all(%2027-01-05T00:00:00, %2027-01-05)
                  ->filter(v|$v.versionTrade.tradeId == 'SOLD SHORT')
                  ->project(~[n: v|$v.versionNumber, status: v|$v.versionStatus, side: v|$v.side, quantity: v|$v.versionQuantity,
                      price: v|$v.versionPrice, payments: v|$v.paymentCount, csa: v|$v.sideLetterCsa, by: v|$v.changedBy,
                      contract: v|$v.versionInstrument.name, book: v|$v.versionBook.name,
                      counterparty: v|$v.versionCounterparty.shortName, signed: v|$v.versionTrade.signedQuantity()])"""));
        assertEquals(List.of("SOLD SHORT|PRICE|GBP|329.875|2027-01-06"), rows("""
                |trade_capture::TradePayment.all(%2027-01-05T00:00:00, %2027-01-05)->filter(p|$p.paymentCurrency == 'GBP')
                  ->project(~[trade: p|$p.paymentTrade.tradeId, id: p|$p.paymentId, ccy: p|$p.paymentCurrency,
                      amount: p|$p.paymentAmount, on: p|$p.payDate])"""));
    }

    @Test
    void everyTermOfALegReadsBackAsItself() throws Exception {
        assertEquals(List.of("EVERY TERM|1|LEG|GBP|1234567.0|2026-01-05|2026-02-06|2026-11-07|2026-12-08|WEEK|2|IMM|9|JOINT|PRECEDING"
                + "|UNADJUSTED|FOLLOWING|PERIOD_START_DISCOUNTED_AFMA|TARGET|MODIFIED_PRECEDING|3|THIRTY_E_360_ISDA|0.031|USD-SOFR"
                + "|0.0042|4|INTERPOLATED|COMPOUNDED_WITH_SPREAD|5|true|6"), rows("""
                |pricing::PrRatePayout.all()->filter(r|$r.instrumentId == 'EVERY TERM')
                  ->project(~[contract: r|$r.instrumentId, version: r|$r.termsVersion, payout: r|$r.payoutId, ccy: r|$r.currency,
                      notional: r|$r.notional, start: r|$r.startDate, firstRegular: r|$r.firstRegularDate,
                      lastRegular: r|$r.lastRegularDate, end: r|$r.endDate, unit: r|$r.frequencyUnit, length: r|$r.frequencyLength,
                      rule: r|$r.rollRule, day: r|$r.rollDay, calendar: r|$r.calendarId, rolls: r|$r.businessDayConvention,
                      starts: r|$r.startDateConvention, ends: r|$r.endDateConvention, timing: r|$r.paymentTiming,
                      payCalendar: r|$r.paymentCalendarId, pays: r|$r.paymentConvention, lag: r|$r.paymentLagDays,
                      dayCount: r|$r.dayCount, fixed: r|$r.fixedRate, index: r|$r.rateIndex, spread: r|$r.spread,
                      fixing: r|$r.fixingOffsetDays, stub: r|$r.stubRate, method: r|$r.overnightMethod,
                      lookback: r|$r.lookbackDays, shift: r|$r.isObservationShift, lockout: r|$r.lockoutDays])"""));
        assertEquals(List.of("DEPOSIT|1|PAID BACK|EUR|1.0E7|2027-06-03|TARGET|MODIFIED_FOLLOWING"), rows("""
                |pricing::PrAmountPayout.all()->filter(a|$a.payoutId == 'PAID BACK')
                  ->project(~[contract: a|$a.instrumentId, version: a|$a.termsVersion, payout: a|$a.payoutId, ccy: a|$a.currency,
                      amount: a|$a.amount, on: a|$a.payDate, calendar: a|$a.paymentCalendarId, rolls: a|$a.businessDayConvention])"""));
    }

    @Test
    void aBookedCashflowKeepsEachOfItsDates() throws Exception {
        assertEquals(List.of("BOOKED CASHFLOWS|1|FLOAT|2|EUR|TERM_INDEX|TERM|2026-12-23|2027-03-23|2026-12-21|2026-12-24|2027-03-24"
                + "|2027-03-25|0.25|0.26|5000000.0|0.01|0.002|-1.0"), rows("""
                |pricing::PrTerms.all(%2026-12-10T22:00:00, %2026-12-10)->filter(t|$t.instrumentId == 'BOOKED CASHFLOWS')
                  ->project(~[contract: t|$t.cashflows.instrumentId, version: t|$t.cashflows.termsVersion, leg: t|$t.cashflows.legId,
                    n: t|$t.cashflows.cfIdx, ccy: t|$t.cashflows.currency, type: t|$t.cashflows.couponType,
                    index: t|$t.cashflows.index.indexKind, start: t|$t.cashflows.accrualStartDate,
                    end: t|$t.cashflows.accrualEndDate, fixing: t|$t.cashflows.fixingDate, obsStart: t|$t.cashflows.obsStartDate,
                    obsEnd: t|$t.cashflows.obsEndDate, pay: t|$t.cashflows.payDate, dcf: t|$t.cashflows.dcf,
                    obsDcf: t|$t.cashflows.obsDcf, notional: t|$t.cashflows.notional, fixed: t|$t.cashflows.fixedRate,
                    spread: t|$t.cashflows.spread, payReceive: t|$t.cashflows.payReceive])"""));
    }

    @Test
    void aDayOffIsRolledAsEachConventionSays() throws Exception {
        assertEquals(List.of(
                "2027-01-30|false|21|2027-02-01|2027-01-29|2027-01-29|2027-01-29|2027-01-29",
                "2027-05-01|false|84|2027-05-03|2027-05-03|2027-04-30|2027-05-03|2027-05-31",
                "2027-05-15|false|94|2027-05-17|2027-05-17|2027-05-14|2027-05-14|2027-05-31"), rows("""
                |pricing::PrCalendarDay.all()->project(~[day: x|$x.calendarDate, open: x|$x.isBusinessDay,
                    number: x|$x.businessDayNumber, following: x|$x.followingDate, modified: x|$x.modifiedFollowingDate,
                    preceding: x|$x.precedingDate, modifiedPreceding: x|$x.modifiedPrecedingDate,
                    monthEnd: x|$x.monthEndBusinessDate])"""));
        assertEquals(List.of("JOINT|TARGET|Euro area"), rows("""
                |pricing::PrJointCalendar.all()->project(~[joint: x|$x.calendarId, joins: x|$x.joinedCalendarId,
                    name: x|$x.joinedCalendar.calendarName])"""));
    }

    @Test
    void aShockToAWholeCurveMovesThePointsItGainsLater() throws Exception {
        assertEquals(List.of("CRISIS|10 DEC CLOSE|10Y|100.0", "CRISIS|10 DEC CLOSE|1Y|100.0", "CRISIS|21 DEC|10Y|100.0",
                "CRISIS|21 DEC|1Y|100.0", "CRISIS|21 DEC|4Y|100.0", "STEEPER|10 DEC CLOSE|10Y|25.0", "STEEPER|21 DEC|10Y|25.0"), rows("""
                |#>{market_data::Store.MD_CURVE_KNOT}#
                  ->join(#>{risk_core::Store.RSK_SCENARIO_SHOCK}#->rename(~PILLAR, ~MOVES)
                      ->join(#>{risk_core::Store.RSK_RISK_FACTOR}#->project(~[F: f|$f.FACTOR_ID, CURVE: f|$f.CURVE_NAME]),
                          JoinKind.INNER, {s, f|$s.FACTOR_ID == $f.F}), JoinKind.INNER,
                      {k, s|($k.CURVE_ID == $s.CURVE) && (($s.MOVES == 'ALL') || ($s.MOVES == $k.PILLAR))})
                  ->project(~[scenario: k|$k.SCENARIO_ID, market: k|$k.MARKET_ID, pillar: k|$k.PILLAR, shock: k|$k.SHOCK_VALUE])"""));
    }

    @Test
    void aScenarioIsItsShocksAndABumpHasNoSeverity() throws Exception {
        assertEquals(List.of(
                "DAILY|Run every day|BASE|No shock|DAILY|BASE|No shock|HYPOTHETICAL|null|null|null|false|null|null|false",
                "DAILY|Run every day|BASE|No shock|DAILY|CRISIS|Rates up and the euro down|HISTORICAL|4|Autumn 2008|10|true|Market risk"
                        + "|2026-01-15|true",
                "DAILY|Run every day|BASE|No shock|DAILY|STEEPER|The long end up|HYPOTHETICAL|null|null|null|false|null|null|false"), rows("""
                |risk_core::RskScenarioSet.all()->project(~[set: s|$s.scenarioSetId, setName: s|$s.setName, baseId: s|$s.baseScenarioId,
                    base: s|$s.baseScenario.scenarioName, of: s|$s.members.scenarioSetId,
                    id: s|$s.members.scenario.scenarioId, name: s|$s.members.scenario.scenarioName,
                    type: s|$s.members.scenario.scenarioType, severity: s|$s.members.scenario.severity,
                    period: s|$s.members.scenario.referencePeriod, days: s|$s.members.scenario.horizonDays,
                    regulatory: s|$s.members.scenario.isRegulatory, owner: s|$s.members.scenario.ownerTeam,
                    approved: s|$s.members.scenario.approvedOn, severe: s|$s.members.scenario.isSevere()])"""));
        assertEquals(List.of("BASE|null|null|null|null|null|null", "CRISIS|EURUSD|Euro in dollars|ALL|RELATIVE|-5.0|PCT",
                "CRISIS|RATES|Euribor zero rates|ALL|ABSOLUTE|100.0|BP", "STEEPER|RATES|Euribor zero rates|10Y|ABSOLUTE|25.0|BP"), rows("""
                |risk_core::RskStressScenario.all()->project(~[scenario: s|$s.scenarioId, factor: s|$s.shocks.factorId,
                    name: s|$s.shocks.factor.factorName, pillar: s|$s.shocks.pillar, type: s|$s.shocks.shockType,
                    value: s|$s.shocks.shockValue, unit: s|$s.shocks.shockUnit])"""));
    }

    @Test
    void aFixingsCorrectionIsUnknownBeforeItArrives() throws Exception {
        assertEquals(List.of("10 DEC CLOSE|0.0205", "10 DEC CLOSE|0.0206", "10 DEC NOON|0.0205"), rows(VALUED + """
                #>{market_data::Store.MD_FIXING}#
                  ->join($valued, JoinKind.INNER, {f, v|($f.FIXING_DATE == $v.MARKET_DATE) && ($f.RECEIVED_AT <= $v.VALUATION_TS)})
                  ->project(~[valuation: f|$f.VALUATION_ID, rate: f|$f.FIXING_RATE]);"""));
        assertEquals(List.of("2026-12-10|false|0.0205", "2026-12-10|true|0.0206"), rows("""
                |market_data::MdRateIndex.all()->filter(i|$i.fixings->isNotEmpty())->project(~[on: i|$i.fixings.fixingDate,
                    late: i|$i.fixings.receivedAt == %2026-12-10T14:00:00, rate: i|$i.fixings.fixingRate])"""));
    }

    @Test
    void aMarketItsCurvesAndItsIndicesReadBackAsThemselves() throws Exception {
        assertEquals(List.of("4 DEC RERUN|4 DEC|2026-12-04|true"), rows("""
                |risk_core::RskValuation.all()->filter(v|$v.valuationId == '4 DEC RERUN')->project(~[id: v|$v.valuationId,
                    market: v|$v.marketId, day: v|$v.market.marketDate, asOf: v|$v.valuationTs == %2026-12-14T12:00:00])"""));
        assertEquals(List.of("MODEL|EUR_3M|BASE|10Y|2036-12-10|0.0274123456789|LINEAR_ZERO|2026-12-10",
                "MODEL|EUR_3M|BASE|1Y|2027-12-10|0.0216|LINEAR_ZERO|2026-12-10"), rows("""
                |market_data::MdMarket.all()->filter(m|$m.marketId == '10 DEC CLOSE')->project(~[model: m|$m.knots.modelId,
                    curve: m|$m.knots.curveId, layer: m|$m.knots.layerId, pillar: m|$m.knots.pillar, on: m|$m.knots.knotDate,
                    value: m|$m.knots.knotValue, method: m|$m.knots.curve.interpMethod, day: m|$m.knots.market.marketDate])"""));
        assertEquals(List.of("MODEL|EUR|EUR_ESTR|EUR_OIS|EUR|DISCOUNT_FACTOR|LOG_LINEAR_DF|FLAT_FORWARD"), rows("""
                |market_data::MdDiscountBinding.all()->project(~[model: b|$b.modelId, ccy: b|$b.currency, csa: b|$b.csa,
                    curve: b|$b.discountCurveId, curveCcy: b|$b.discountCurve.currency, holds: b|$b.discountCurve.knotValueKind,
                    method: b|$b.discountCurve.interpMethod, after: b|$b.discountCurve.extrapMethod])"""));
        assertEquals(List.of("AN INDEX|GBP|TERM|6|WEEK|THIRTY_E_360_ISDA|PRECEDING|false|JOINT|1|null",
                "EUR-EURIBOR-3M|EUR|TERM|3|MONTH|ACT_360|MODIFIED_FOLLOWING|true|TARGET|2|Euro area"), rows("""
                |market_data::MdRateIndex.all()->filter(i|$i.indexKind == market_data::MdRateIndexKind.TERM)
                  ->project(~[index: i|$i.rateIndex, ccy: i|$i.currency, kind: i|$i.indexKind, length: i|$i.tenorLength,
                      unit: i|$i.tenorUnit, dayCount: i|$i.dayCount, rolls: i|$i.businessDayConvention, monthEnd: i|$i.isEndOfMonth,
                      calendar: i|$i.fixingCalendarId, offset: i|$i.fixingOffsetDays, name: i|$i.fixingCalendar.calendarName])"""));
        assertEquals(List.of("RATES|MODEL"), rows("""
                |risk_core::RskRatesFactor.all()->project(~[factor: f|$f.factorId, model: f|$f.curves.modelId])"""));
    }

    @Test
    void oneIndexHasACurveAtEachClearingHouse() throws Exception {
        assertEquals(List.of("MODEL|EUREX|EUR-EURIBOR-3M|EUR_3M_EUREX|FLAT_ZERO|3", "MODEL|EUR_ESTR|EUR-EURIBOR-3M|EUR_3M|FLAT_ZERO|3"), rows("""
                |market_data::MdIndexBinding.all()->project(~[model: b|$b.modelId, csa: b|$b.csa, index: b|$b.rateIndex,
                    curve: b|$b.projCurveId, after: b|$b.projCurve.extrapMethod, months: b|$b.index.tenorLength])"""));
    }

    @Test
    void aBookNamesItsLegalEntity() throws Exception {
        assertEquals(List.of("LONDON|LONDON", "PARIS|PARIS"), rows("""
                |core_book::Book.all()->project(~[book: x|$x.bookId, entity: x|$x.legalEntityId])"""));
    }
}
