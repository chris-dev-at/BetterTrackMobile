package at.bettertrack.app.tracking

/**
 * Known finance apps by package name, for preselecting them in the app picker.
 *
 * Every id here was checked against its Google Play listing (December 2026)
 * unless marked otherwise. Do not add one from memory: a wrong id is silently
 * useless, and a squatted one would preselect a stranger's app.
 */
internal object FinanceAppCatalog {

    /** Posts Google Wallet's payment notifications on most phones. */
    const val GOOGLE_PLAY_SERVICES = "com.google.android.gms"

    /** Banks, brokers, wallets, crypto and payment apps: ticked once, on the first visit. */
    val PRESELECT: Set<String> = setOf(
        // ── Austria ──
        "at.erstebank.george",                   // George Österreich (Erste Bank, Sparkasse)
        "at.erstebank.george.business",          // George Business
        "at.rsg.pfp",                            // Mein ELBA (Raiffeisen)
        "at.raiffeisen.mobilepay",               // RaiPay Österreich
        "com.isis_papyrus.hypo_pay_eyewdg",      // HYPO Mein ELBA
        "com.isis_papyrus.bankdirekt_pay_eyewdg", // bankdirekt.at Mein ELBA
        "com.bankaustria.android.olb",           // Bank Austria MobileBanking
        "com.bawagpsk.bawagpsk",                 // BAWAG Banking App (formerly klar)
        "at.bawag.ebics.businessbanking",        // BAWAG Business Banking
        "com.easybank.easybank",                 // easybank Austria
        "at.hellobank.hellomarkets",             // easybank Markets
        "at.volksbank.volksbankmobile",          // Volksbank hausbanking
        "at.volksbank.quickcheck",               // Volksbank Quick
        "at.oberbank.mbanking",                  // Oberbank
        "at.btv.mbanking",                       // BTV Banking
        "com.hypotirol.mobilebanking",           // Hypo Tirol
        "at.hyponoe.mobilebanking",              // HYPO NOE
        "at.hypovbg.banking",                    // Hypo Vorarlberg
        "at.bank99.meine.meine",                 // meine99 (bank99)
        "at.dad.banking",                        // DADAT Banking
        "at.dad",                                // DADAT Trading
        "at.schelhammer.banking",                // Schelhammer
        "at.arz.ebpschoeller",                   // Schoellerbank
        "at.generalibank.generalimobile",        // Generali Bank
        "at.santanderconsumer.oksantander",      // Santander Consumer Bank
        "com.cardcomplete.completecontrol",      // card complete
        "at.paylife.sesam",                      // PayLife
        "de.xcom.flatexat",                      // flatex next AT
        "com.bitpanda.bitpanda",                 // Bitpanda
        "com.spt.bluecode",                      // Bluecode
        // ── Germany ──
        "com.starfinanz.smob.android.sfinanzstatus", // Sparkasse
        "com.s_payment.mobiles_bezahlen",        // Sparkasse Mobiles Bezahlen
        "de.fiduciagad.banking.vr",              // VR Banking (Volksbanken Raiffeisenbanken)
        "de.sparda.banking.app",                 // SpardaBanking
        "de.ingdiba.bankingapp",                 // ING Deutschland
        "com.dkbcodefactory.banking",            // DKB
        "de.comdirect.app",                      // comdirect
        "de.commerzbanking.mobil",               // Commerzbank
        "com.db.pwcc.dbmobile",                  // Deutsche Bank
        "de.postbank.banking",                   // Postbank
        "de.consorsbank",                        // Consorsbank
        "eu.unicreditgroup.hvbapptan",           // HypoVereinsbank
        "com.targo_prod.bad",                    // TARGOBANK
        "de.santander.presentation",             // Openbank Deutschland (formerly Santander)
        "com.barclaycard.germany",               // easybank Deutschland (formerly Barclays)
        "de.c24.bankapp",                        // C24
        "one.tomorrow.app",                      // Tomorrow
        "de.xcom.flatexde",                      // flatex next DE
        "de.smartbroker",                        // SMARTBROKER+
        "de.sbroker.app",                        // S Broker
        "de.gratisbroker.android.mobileapp",     // finanzen invest (formerly ZERO)
        "de.boersestuttgart.mobile",             // Börse Stuttgart
        "de.bisonapp",                           // BISON
        // ── European banks and neobrokers ──
        "de.traderepublic.app",                  // Trade Republic
        "capital.scalable.droid",                // Scalable Capital
        "com.revolut.revolut",                   // Revolut
        "com.revolut.business",                  // Revolut Business
        "de.number26.android",                   // N26
        "com.transferwise.android",              // Wise
        "com.bunq.android",                      // bunq
        "vivid.money",                           // Vivid
        "com.ing.banking",                       // ING (other countries)
        "com.unicredit",                         // UniCredit
        "eu.qonto.qonto",                        // Qonto
        "com.monese.monese.live",                // Monese
        "com.etoro.openbook",                    // eToro
        "nl.degiro.trader",                      // DEGIRO
        "atws.app",                              // IBKR Mobile
        "com.ibkr.gt.app",                       // IBKR GlobalTrader
        "com.avuscapital.trading212",            // Trading 212
        "com.xtb.xmobile2",                      // XTB
        "com.swissquote.android",                // Swissquote
        "com.saxobank.investor",                 // SaxoInvestor
        "com.getbux.android.stocks",             // BUX
        "com.robinhood.android",                 // Robinhood
        // ── Payment and cards ──
        "com.google.android.apps.walletnfcrel",  // Google Wallet
        "com.samsung.android.spay",              // Samsung Wallet
        "com.paypal.android.p2pmobile",          // PayPal
        "com.myklarnamobile",                    // Klarna
        "com.imaginecurve.curve.prd",            // Curve
        "com.americanexpress.android.acctsvcs.de", // Amex Deutschland
        "com.americanexpress.android.acctsvcs.us", // Amex
        "com.advanzia.mobile",                   // Advanzia
        "com.satispay.customer",                 // Satispay
        "com.sumup.pay",                         // SumUp Pay
        "com.moneybookers.skrillpayments",       // Skrill
        "com.moneybookers.skrillpayments.neteller", // Neteller
        "at.paysafecard.android",                // PaysafeCard
        "com.wirex",                             // Wirex
        // ── Crypto ──
        "com.coinbase.android",                  // Coinbase
        "org.toshi",                             // Coinbase Wallet
        // Binance is not listed on Play in the EU; id confirmed by Exodus Privacy,
        // MixRank and mirror listings rather than by a live Play page.
        "com.binance.dev",
        "com.kraken.invest.app",                 // Kraken
        "com.kraken.trade",                      // Kraken Pro
        "com.kraken.superwallet",                // Kraken Wallet
        "co.mona.android",                       // Crypto.com
        "com.crypto.exchange",                   // Crypto.com Exchange
        "net.bitstamp.app",                      // Bitstamp
        "com.okinc.okex.gp",                     // OKX
        "com.bybit.app",                         // Bybit
        "com.bitfinex.mobileapp",                // Bitfinex
        "com.bitvavo.android",                   // Bitvavo
        "com.nexowallet",                        // Nexo
        "com.ledger.live",                       // Ledger Wallet
        "io.metamask",                           // MetaMask
        "com.wallet.crypto.trustapp",            // Trust Wallet
    )

    /**
     * Approval and TAN apps. Offered, never ticked: they announce logins, not
     * bookings, and what they show is exactly what should travel least.
     */
    val SUGGEST_ONLY: Set<String> = setOf(
        "at.volksbank.smartid",                  // Volksbank ID
        "at.oberbank.securityapp",               // Oberbank Security App
        "at.btv.securityapp",                    // BTV Security
        "at.bank99.meine.okay",                  // okay99
        "at.dad.smartid",                        // DADAT ID
        "at.generalibank.smartid",               // Generali Bank smartID
        "com.starfinanz.mobile.android.pushtan", // S-pushTAN
        "de.fiduciagad.securego.vr",             // VR SecureGo plus
        "com.commerzbank.photoTAN",              // Commerzbank photoTAN
        "com.db.pbc.phototan.db",                // Deutsche Bank photoTAN
        "de.postbank.bestsign",                  // Postbank BestSign
        "de.gratisbroker.android.securetan",     // finanzen invest Secure TAN
        "com.hanseaticbank.secure",              // Hanseatic Bank Secure
        "de.payback.client.android",             // PAYBACK (PAYBACK Pay)
    )

    private val LABEL_WORDS = setOf(
        "bank", "banking", "sparkasse", "raiffeisen", "volksbank", "broker", "depot",
        "wallet", "crypto", "krypto", "bitcoin", "payments", "kreditkarte",
    )
    private val LABEL_ENDINGS = listOf("bank", "banking", "sparkasse", "broker", "kasse")
    private val PACKAGE_SEGMENTS = setOf("bank", "banking", "mbanking", "mobilebanking", "wallet", "broker", "brokerage")

    /**
     * Whole words and package segments only, and only ever a SUGGESTION:
     * "Powerbank" or a food bank may turn up in the list, never in the picks.
     */
    fun looksFinancial(packageName: String, label: String): Boolean {
        val words = label.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        if (words.any { word -> word in LABEL_WORDS || LABEL_ENDINGS.any { word.length > it.length && word.endsWith(it) } }) {
            return true
        }
        return packageName.lowercase().split('.', '_').any { it in PACKAGE_SEGMENTS }
    }
}
