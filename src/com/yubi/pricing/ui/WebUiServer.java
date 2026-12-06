package com.yubi.pricing.ui;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yubi.pricing.engine.BondPricer;
import com.yubi.pricing.engine.CashFlowSchedule;
import com.yubi.pricing.engine.CashFlowSchedule.CashFlow;
import com.yubi.pricing.engine.CsvMarketLoader;
import com.yubi.pricing.engine.CsvMarketLoader.MarketEntry;
import com.yubi.pricing.engine.CurveBootstrapper;
import com.yubi.pricing.engine.CurveBootstrapper.ParQuote;
import com.yubi.pricing.engine.FastBatchPricer;
import com.yubi.pricing.engine.RiskAnalytics;
import com.yubi.pricing.engine.RiskAnalytics.CallableMetrics;
import com.yubi.pricing.engine.RiskAnalytics.ShockPoint;
import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.BusinessDayConvention;
import com.yubi.pricing.model.DayCountConvention;
import com.yubi.pricing.model.PricingResult;
import com.yubi.pricing.model.YieldCurve;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

/**
 * Zero-dependency, 100% offline, ultra-low-latency Web UI powered by
 * JDK 21's built-in HttpServer and Virtual Threads.
 */
public final class WebUiServer {

    private static final byte[] HTML_BYTES = buildHtml().getBytes(StandardCharsets.UTF_8);
    private static final YieldCurve BOOTSTRAPPED_CURVE = CurveBootstrapper.bootstrapFromPar(new ParQuote[]{
            new ParQuote(0.5, 0.0410, 2),
            new ParQuote(1.0, 0.0425, 2),
            new ParQuote(2.0, 0.0440, 2),
            new ParQuote(5.0, 0.0462, 2),
            new ParQuote(10.0, 0.0488, 2),
            new ParQuote(30.0, 0.0512, 2)
    });

    private WebUiServer() {}

    public static void start(int port, Path csvPath) throws IOException {
        start(port, csvPath, false);
    }

    public static void start(int port, Path csvPath, boolean bindAllInterfaces) throws IOException {
        InetAddress addr = bindAllInterfaces ? InetAddress.getByName("0.0.0.0") : InetAddress.getLoopbackAddress();
        HttpServer server = HttpServer.create(new InetSocketAddress(addr, port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        server.createContext("/", ex -> send(ex, 200, "text/html; charset=UTF-8", HTML_BYTES));
        server.createContext("/api/presets", ex -> handlePresets(ex, csvPath));
        server.createContext("/api/price", WebUiServer::handlePrice);
        server.createContext("/api/benchmark", WebUiServer::handleBenchmark);

        server.start();
        System.out.println("=================================================================");
        System.out.println("Yubi Bond Pricing Desk (Offline Low-Latency UI) is LIVE!");
        System.out.println("Open in browser: http://localhost:" + port);
        System.out.println("Press Ctrl+C to stop.");
        System.out.println("=================================================================");
    }

    private static void handlePresets(HttpExchange ex, Path csvPath) throws IOException {
        try {
            List<MarketEntry> entries = Files.exists(csvPath) ? CsvMarketLoader.load(csvPath) : List.of();
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < entries.size(); i++) {
                MarketEntry e = entries.get(i);
                BondTermSheet b = e.bond();
                if (i > 0) sb.append(',');
                sb.append(String.format(Locale.US,
                        "{\"bondId\":\"%s\",\"faceValue\":%s,\"couponRate\":%s,\"frequency\":%d,"
                                + "\"issueDate\":\"%s\",\"maturityDate\":\"%s\",\"dayCount\":\"%s\","
                                + "\"businessDay\":\"%s\",\"baseDemand\":%s,\"elasticityK\":%s,"
                                + "\"settlementDate\":\"%s\",\"marketYield\":%s}",
                        esc(b.bondId()), b.faceValue().toPlainString(), b.couponRate().toPlainString(), b.frequency(),
                        b.issueDate(), b.maturityDate(), b.dayCount().name(), b.businessDay().name(),
                        b.baseDemand().toPlainString(), b.elasticityK().toPlainString(),
                        e.settlementDate(), e.marketYield().toPlainString()
                ));
            }
            sb.append(']');
            send(ex, 200, "application/json; charset=UTF-8", sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception err) {
            sendError(ex, 500, err.getMessage());
        }
    }

    private static void handlePrice(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "POST required");
            return;
        }
        try {
            long t0 = System.nanoTime();
            Map<String, String> p = parseForm(readBody(ex));

            String bondId = p.getOrDefault("bondId", "CUSTOM-BOND");
            BigDecimal face = new BigDecimal(p.getOrDefault("faceValue", "1000"));
            BigDecimal coupon = new BigDecimal(p.getOrDefault("couponRate", "0.05"));
            int freq = Integer.parseInt(p.getOrDefault("frequency", "2"));
            LocalDate issue = LocalDate.parse(p.getOrDefault("issueDate", "2024-05-15"));
            LocalDate maturity = LocalDate.parse(p.getOrDefault("maturityDate", "2034-05-15"));
            LocalDate settlement = LocalDate.parse(p.getOrDefault("settlementDate", "2026-06-15"));
            DayCountConvention dc = DayCountConvention.valueOf(p.getOrDefault("dayCount", "ACT_ACT_ICMA"));
            BusinessDayConvention bdc = BusinessDayConvention.valueOf(p.getOrDefault("businessDay", "MODIFIED_FOLLOWING"));
            BigDecimal baseDemand = new BigDecimal(p.getOrDefault("baseDemand", "10000"));
            BigDecimal elasticityK = new BigDecimal(p.getOrDefault("elasticityK", "-1.25"));

            BondTermSheet bond = new BondTermSheet(bondId, face, coupon, freq, issue, maturity, dc, bdc, baseDemand, elasticityK);

            String mode = p.getOrDefault("mode", "YIELD");
            PricingResult res;
            if ("PRICE".equalsIgnoreCase(mode)) {
                BigDecimal targetClean = new BigDecimal(p.getOrDefault("targetPrice", "985.0"));
                BigDecimal solvedYtm = BondPricer.solveYieldToMaturity(bond, settlement, targetClean);
                res = BondPricer.priceFromYield(bond, settlement, solvedYtm);
            } else if ("CURVE".equalsIgnoreCase(mode)) {
                double zBps = Double.parseDouble(p.getOrDefault("zSpreadBps", "50.0"));
                res = BondPricer.priceFromCurve(bond, settlement, BOOTSTRAPPED_CURVE, zBps / 10_000.0);
            } else {
                BigDecimal ytm = new BigDecimal(p.getOrDefault("ytm", "0.0475"));
                res = BondPricer.priceFromYield(bond, settlement, ytm);
            }

            BigDecimal zSpread = BondPricer.solveZSpread(bond, settlement, BOOTSTRAPPED_CURVE, res.cleanPrice());
            BigDecimal fdDv01 = RiskAnalytics.finiteDiffDv01(bond, settlement, res.yieldToMaturity());

            String callDateStr = p.getOrDefault("callDate", "").trim();
            CallableMetrics callable = null;
            if (!callDateStr.isEmpty()) {
                BigDecimal callPrice = new BigDecimal(p.getOrDefault("callPrice", face.toPlainString()));
                callable = RiskAnalytics.callableMetrics(bond, settlement, res.cleanPrice(), LocalDate.parse(callDateStr), callPrice);
            }

            int[] shocks = {-200, -100, -50, -25, 0, 25, 50, 100, 200};
            List<ShockPoint> ladder = RiskAnalytics.shockLadder(bond, settlement, res.yieldToMaturity(), shocks);
            List<CashFlow> flows = CashFlowSchedule.generate(bond, settlement);

            double computeMicros = (System.nanoTime() - t0) / 1_000.0;

            StringBuilder sb = new StringBuilder(4096);
            sb.append(String.format(Locale.US,
                    "{\"computeMicros\":%.2f,\"bondId\":\"%s\",\"cleanPrice\":%s,\"dirtyPrice\":%s,"
                            + "\"accruedInterest\":%s,\"ytm\":%s,\"macDur\":%s,\"modDur\":%s,"
                            + "\"convexity\":%s,\"dv01\":%s,\"fdDv01\":%s,\"zSpreadBps\":%.2f,"
                            + "\"projectedDemand\":%s,\"elasticity\":%s,",
                    computeMicros, esc(res.bondId()),
                    res.cleanPrice(), res.dirtyPrice(), res.accruedInterest(),
                    res.yieldToMaturity(), res.macaulayDuration(), res.modifiedDuration(),
                    res.convexity(), res.dv01(), fdDv01, zSpread.doubleValue() * 10_000.0,
                    res.projectedDemand(), res.priceElasticityOfDemand()));

            if (callable != null) {
                sb.append(String.format(Locale.US,
                        "\"callable\":{\"ytm\":%.8f,\"ytc\":%.8f,\"ytw\":%.8f,\"callActive\":%b},",
                        callable.yieldToMaturity(), callable.yieldToCall(), callable.yieldToWorst(), callable.callActive()));
            } else {
                sb.append("\"callable\":null,");
            }

            sb.append("\"ladder\":[");
            for (int i = 0; i < ladder.size(); i++) {
                ShockPoint sp = ladder.get(i);
                if (i > 0) sb.append(',');
                sb.append(String.format(Locale.US,
                        "{\"bps\":%d,\"yield\":%.6f,\"exact\":%.4f,\"taylor\":%.4f,\"error\":%.6f,\"demand\":%.2f}",
                        sp.shockBps(), sp.shockedYield(), sp.exactCleanPrice(), sp.taylorApproxPrice(), sp.approxError(), sp.projectedDemand()));
            }
            sb.append("],\"flows\":[");
            int limit = Math.min(flows.size(), 60);
            for (int i = 0; i < limit; i++) {
                CashFlow cf = flows.get(i);
                if (i > 0) sb.append(',');
                sb.append(String.format(Locale.US,
                        "{\"start\":\"%s\",\"pay\":\"%s\",\"coupon\":%.4f,\"principal\":%.4f,\"total\":%.4f}",
                        cf.periodStart(), cf.paymentDate(), cf.couponAmount().doubleValue(),
                        cf.principalAmount().doubleValue(), cf.totalAmount().doubleValue()));
            }
            sb.append("]}");

            send(ex, 200, "application/json; charset=UTF-8", sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception err) {
            sendError(ex, 400, err.getMessage());
        }
    }

    private static void handleBenchmark(HttpExchange ex) throws IOException {
        try {
            int batchSize = 10_000;
            LocalDate settlement = LocalDate.of(2026, 6, 15);
            List<BondTermSheet> batch = new ArrayList<>(batchSize);
            List<BigDecimal> yields = new ArrayList<>(batchSize);
            double[] yDoubles = new double[batchSize];
            DayCountConvention[] dcs = DayCountConvention.values();

            for (int i = 0; i < batchSize; i++) {
                batch.add(new BondTermSheet(
                        "B-" + i, new BigDecimal("1000"), BigDecimal.valueOf(0.03 + (i % 50) * 0.001),
                        (i % 5 == 0) ? 0 : 2, LocalDate.of(2024, 1, 15), LocalDate.of(2029 + (i % 10), 1, 15),
                        dcs[i % dcs.length], BusinessDayConvention.MODIFIED_FOLLOWING,
                        new BigDecimal("1000"), new BigDecimal("-1.5")
                ));
                double y = 0.035 + (i % 40) * 0.001;
                yields.add(BigDecimal.valueOf(y));
                yDoubles[i] = y;
            }

            // Warmup both paths
            for (int i = 0; i < 400; i++) {
                BondPricer.priceFromYield(batch.get(i), settlement, yields.get(i));
                FastBatchPricer.price(batch.get(i), settlement, yDoubles[i]);
            }

            long[] exactLat = new long[batchSize];
            long t0 = System.nanoTime();
            IntStream.range(0, batchSize).parallel().forEach(i -> {
                long s = System.nanoTime();
                BondPricer.priceFromYield(batch.get(i), settlement, yields.get(i));
                exactLat[i] = System.nanoTime() - s;
            });
            long exactNs = System.nanoTime() - t0;

            long[] fastLat = new long[batchSize];
            long t1 = System.nanoTime();
            IntStream.range(0, batchSize).parallel().forEach(i -> {
                long s = System.nanoTime();
                FastBatchPricer.price(batch.get(i), settlement, yDoubles[i]);
                fastLat[i] = System.nanoTime() - s;
            });
            long fastNs = System.nanoTime() - t1;

            Arrays.sort(exactLat);
            Arrays.sort(fastLat);

            String json = String.format(Locale.US,
                    "{\"batchSize\":%d,\"exact\":{\"ms\":%.2f,\"throughput\":%.0f,\"p50\":%.2f,\"p95\":%.2f,\"p99\":%.2f},"
                            + "\"fast\":{\"ms\":%.2f,\"throughput\":%.0f,\"p50\":%.2f,\"p95\":%.2f,\"p99\":%.2f},\"speedup\":%.2f}",
                    batchSize,
                    exactNs / 1e6, batchSize / (exactNs / 1e9), exactLat[5000] / 1e3, exactLat[9500] / 1e3, exactLat[9900] / 1e3,
                    fastNs / 1e6, batchSize / (fastNs / 1e9), fastLat[5000] / 1e3, fastLat[9500] / 1e3, fastLat[9900] / 1e3,
                    (double) exactNs / Math.max(1, fastNs));

            send(ex, 200, "application/json; charset=UTF-8", json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception err) {
            sendError(ex, 500, err.getMessage());
        }
    }

    private static void send(HttpExchange ex, int status, String contentType, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }

    private static void sendError(HttpExchange ex, int status, String msg) throws IOException {
        byte[] b = ("{\"error\":\"" + esc(msg == null ? "error" : msg) + "\"}").getBytes(StandardCharsets.UTF_8);
        send(ex, status, "application/json; charset=UTF-8", b);
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            byte[] buf = is.readNBytes(16_385);
            if (buf.length > 16_384) {
                throw new IllegalArgumentException("Request body exceeds 16 KB limit");
            }
            return new String(buf, StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> map = new HashMap<>();
        for (String pair : body.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = java.net.URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String v = java.net.URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }

    private static String buildHtml() {
        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Yubi High-Precision Bond Pricing Desk</title>
<style>
  :root{--bg:#0b101b;--card:#121927;--border:#233046;--text:#e5ecf6;--muted:#8b9bb4;--acc:#38bdf8;--good:#34d399;--warn:#fbbf24;}
  *{box-sizing:border-box;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;}
  body{margin:0;background:var(--bg);color:var(--text);padding:18px;font-size:13px;}
  header{display:flex;justify-content:space-between;align-items:center;border-bottom:1px solid var(--border);padding-bottom:12px;margin-bottom:16px;}
  h1{margin:0;font-size:18px;letter-spacing:-.2px;}
  .sub{color:var(--muted);font-size:12px;margin-top:2px;}
  .pill{background:#172554;color:#93c5fd;padding:4px 10px;border-radius:999px;font-weight:600;font-size:12px;}
  .grid{display:grid;grid-template-columns:320px 1fr;gap:16px;}
  .card{background:var(--card);border:1px solid var(--border);border-radius:10px;padding:14px;}
  .kpis{display:grid;grid-template-columns:repeat(4,1fr);gap:10px;margin-bottom:14px;}
  .kpi{background:#0f1623;border:1px solid var(--border);border-radius:8px;padding:10px;}
  .kpi .lbl{color:var(--muted);font-size:11px;text-transform:uppercase;}
  .kpi .val{font-size:17px;font-weight:700;margin-top:4px;font-variant-numeric:tabular-nums;}
  label{display:block;color:var(--muted);font-size:11px;margin:8px 0 3px;}
  input,select{width:100%;background:#0b101b;border:1px solid var(--border);color:var(--text);padding:6px 8px;border-radius:6px;font-size:12px;}
  .row2{display:grid;grid-template-columns:1fr 1fr;gap:8px;}
  button{background:var(--acc);color:#06111f;border:0;padding:8px 12px;border-radius:6px;font-weight:700;cursor:pointer;margin-top:10px;width:100%;}
  button.sec{background:#1e293b;color:var(--text);border:1px solid var(--border);}
  .charts{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-bottom:14px;}
  canvas{width:100%;height:200px;background:#0b101b;border:1px solid var(--border);border-radius:8px;}
  table{width:100%;border-collapse:collapse;font-size:12px;font-variant-numeric:tabular-nums;}
  th,td{padding:6px 8px;border-bottom:1px solid var(--border);text-align:right;}
  th:first-child,td:first-child{text-align:left;}
  th{color:var(--muted);font-weight:600;}
  .tabs{display:flex;gap:8px;margin-bottom:10px;}
  .tab{padding:5px 10px;border-radius:6px;cursor:pointer;background:#0b101b;border:1px solid var(--border);color:var(--muted);}
  .tab.active{background:#172554;color:#93c5fd;border-color:#2563eb;}
  @media(max-width:980px){.grid,.charts,.kpis{grid-template-columns:1fr;}}
</style>
</head>
<body>
<header>
  <div>
    <h1>Yubi High-Precision Fixed-Income Pricing Desk</h1>
    <div class="sub">100% Offline Virtual-Thread Engine • 20-Digit BigDecimal Accruals • Bootstrapped Spot Curve &amp; Primitive Fast-Path</div>
  </div>
  <div class="pill" id="latencyBadge">Compute: -- us</div>
</header>

<div class="grid">
  <div class="card">
    <label>Load CSV Preset (data/sample_market.csv)</label>
    <select id="presetSelect" onchange="applyPreset()"></select>

    <div class="row2">
      <div><label>Bond ID</label><input id="bondId" value="UST-10Y-SEMI"></div>
      <div><label>Face Value</label><input id="faceValue" type="number" step="100" value="1000"></div>
    </div>
    <div class="row2">
      <div><label>Coupon Rate (dec)</label><input id="couponRate" type="number" step="0.001" value="0.045"></div>
      <div><label>Freq / Yr</label><select id="frequency"><option value="2">2 (Semi)</option><option value="1">1 (Annual)</option><option value="4">4 (Quart)</option><option value="12">12 (Month)</option><option value="0">0 (Zero)</option></select></div>
    </div>
    <div class="row2">
      <div><label>Issue Date</label><input id="issueDate" type="date" value="2024-05-15"></div>
      <div><label>Maturity Date</label><input id="maturityDate" type="date" value="2034-05-15"></div>
    </div>
    <div class="row2">
      <div><label>Settlement Date</label><input id="settlementDate" type="date" value="2026-06-15"></div>
      <div><label>Day Count</label><select id="dayCount"><option>ACT_ACT_ICMA</option><option>THIRTY_360_US</option><option>ACT_365F</option><option>ACT_360</option></select></div>
    </div>
    <div class="row2">
      <div><label>Business Day Rule</label><select id="businessDay"><option>MODIFIED_FOLLOWING</option><option>FOLLOWING</option><option>PRECEDING</option><option>UNADJUSTED</option></select></div>
      <div><label>Pricing Mode</label><select id="mode" onchange="toggleMode()"><option value="YIELD">From Yield</option><option value="PRICE">Solve YTM (Price)</option><option value="CURVE">Spot Curve + Z-Spread</option></select></div>
    </div>
    <div class="row2" id="yieldRow">
      <div><label>Yield-to-Maturity</label><input id="ytm" type="number" step="0.0005" value="0.0475"></div>
      <div><label>Elasticity (k)</label><input id="elasticityK" type="number" step="0.05" value="-1.25"></div>
    </div>
    <div class="row2" id="priceRow" style="display:none">
      <div><label>Target Clean Price</label><input id="targetPrice" type="number" step="0.5" value="985.00"></div>
      <div><label>Z-Spread (bps)</label><input id="zSpreadBps" type="number" step="5" value="50"></div>
    </div>
    <div class="row2">
      <div><label>Base Demand Q0</label><input id="baseDemand" type="number" value="10000"></div>
      <div><label>Call Date (Optional)</label><input id="callDate" type="date"></div>
    </div>

    <button onclick="runPrice()">Price &amp; Analyze Instrument</button>
    <button class="sec" onclick="runBenchmark()">Run 10,000-Bond Exact vs Fast Benchmark</button>
    <div id="benchBox" style="margin-top:10px;font-size:12px;color:var(--muted);"></div>
  </div>

  <div>
    <div class="kpis">
      <div class="kpi"><div class="lbl">Clean Price</div><div class="val" id="kClean">--</div></div>
      <div class="kpi"><div class="lbl">Dirty / Accrued</div><div class="val" id="kDirty">--</div></div>
      <div class="kpi"><div class="lbl">YTM / YTW</div><div class="val" id="kYtm">--</div></div>
      <div class="kpi"><div class="lbl">Z-Spread (Bootstrapped)</div><div class="val" id="kZ">--</div></div>
      <div class="kpi"><div class="lbl">Mod Dur / Convexity</div><div class="val" id="kDur">--</div></div>
      <div class="kpi"><div class="lbl">DV01 (Analytic / FD)</div><div class="val" id="kDv01">--</div></div>
      <div class="kpi"><div class="lbl">Projected Demand</div><div class="val" id="kDemand">--</div></div>
      <div class="kpi"><div class="lbl">Point Elasticity</div><div class="val" id="kElast">--</div></div>
    </div>

    <div class="charts">
      <div class="card"><div class="lbl" style="margin-bottom:6px;color:var(--muted)">Price–Yield Curve (Exact vs Taylor)</div><canvas id="cYield" width="460" height="200"></canvas></div>
      <div class="card"><div class="lbl" style="margin-bottom:6px;color:var(--muted)">Demand Elasticity Curve Q(P)</div><canvas id="cDemand" width="460" height="200"></canvas></div>
    </div>

    <div class="card">
      <div class="tabs">
        <div class="tab active" onclick="showTab('ladder',this)">Yield Shock Ladder (-200 to +200 bps)</div>
        <div class="tab" onclick="showTab('flows',this)">Cash-Flow Schedule</div>
      </div>
      <div id="tabLadder" style="max-height:240px;overflow:auto;"><table><thead><tr><th>Shock</th><th>Yield</th><th>Exact Price</th><th>Taylor Approx</th><th>Error</th><th>Demand</th></tr></thead><tbody id="tbLadder"></tbody></table></div>
      <div id="tabFlows" style="display:none;max-height:240px;overflow:auto;"><table><thead><tr><th>Period Start</th><th>Pay Date</th><th>Coupon</th><th>Principal</th><th>Total Flow</th></tr></thead><tbody id="tbFlows"></tbody></table></div>
    </div>
  </div>
</div>

<script>
let presets = [];
async function init(){
  const r = await fetch('/api/presets');
  presets = await r.json();
  const sel = document.getElementById('presetSelect');
  presets.forEach((p,i)=>{
    const o = document.createElement('option');
    o.value = i; o.textContent = p.bondId + ' (' + p.dayCount + ', y=' + (p.marketYield*100).toFixed(2) + '%)';
    sel.appendChild(o);
  });
  if(presets.length) applyPreset(); else runPrice();
}
function applyPreset(){
  const p = presets[document.getElementById('presetSelect').value];
  if(!p) return;
  ['bondId','faceValue','couponRate','frequency','issueDate','maturityDate','settlementDate','dayCount','businessDay','baseDemand','elasticityK'].forEach(k=>document.getElementById(k).value=p[k]);
  document.getElementById('ytm').value = p.marketYield;
  runPrice();
}
function toggleMode(){
  const m = document.getElementById('mode').value;
  document.getElementById('yieldRow').style.display = m==='YIELD' ? 'grid' : 'none';
  document.getElementById('priceRow').style.display = m==='YIELD' ? 'none' : 'grid';
}
function showTab(name,el){
  document.querySelectorAll('.tab').forEach(t=>t.classList.remove('active'));
  el.classList.add('active');
  document.getElementById('tabLadder').style.display = name==='ladder'?'block':'none';
  document.getElementById('tabFlows').style.display = name==='flows'?'block':'none';
}
async function runPrice(){
  const fields=['bondId','faceValue','couponRate','frequency','issueDate','maturityDate','settlementDate','dayCount','businessDay','mode','ytm','targetPrice','zSpreadBps','baseDemand','elasticityK','callDate'];
  const body = new URLSearchParams();
  fields.forEach(f=>body.append(f, document.getElementById(f).value));
  const r = await fetch('/api/price',{method:'POST',body});
  const d = await r.json();
  if(d.error){alert(d.error);return;}
  document.getElementById('latencyBadge').textContent = 'Compute: ' + d.computeMicros.toFixed(0) + ' us';
  document.getElementById('kClean').textContent = Number(d.cleanPrice).toFixed(4);
  document.getElementById('kDirty').textContent = Number(d.dirtyPrice).toFixed(2) + ' / ' + Number(d.accruedInterest).toFixed(2);
  document.getElementById('kYtm').textContent = (d.ytm*100).toFixed(3) + '%' + (d.callable ? ' (YTW ' + (d.callable.ytw*100).toFixed(2) + '%)' : '');
  document.getElementById('kZ').textContent = d.zSpreadBps.toFixed(1) + ' bps';
  document.getElementById('kDur').textContent = Number(d.modDur).toFixed(3) + ' / ' + Number(d.convexity).toFixed(2);
  document.getElementById('kDv01').textContent = Number(d.dv01).toFixed(4) + ' / ' + Number(d.fdDv01).toFixed(4);
  document.getElementById('kDemand').textContent = Number(d.projectedDemand).toFixed(1);
  document.getElementById('kElast').textContent = Number(d.elasticity).toFixed(4);

  document.getElementById('tbLadder').innerHTML = d.ladder.map(s=>
    `<tr><td>${s.bps>0?'+':''}${s.bps} bps</td><td>${(s.yield*100).toFixed(2)}%</td><td>${s.exact.toFixed(4)}</td><td>${s.taylor.toFixed(4)}</td><td>${s.error.toFixed(5)}</td><td>${s.demand.toFixed(1)}</td></tr>`
  ).join('');
  document.getElementById('tbFlows').innerHTML = d.flows.map(f=>
    `<tr><td>${f.start}</td><td>${f.pay}</td><td>${f.coupon.toFixed(4)}</td><td>${f.principal.toFixed(2)}</td><td>${f.total.toFixed(4)}</td></tr>`
  ).join('');

  drawChart('cYield', d.ladder.map(s=>s.bps), d.ladder.map(s=>s.exact), d.ladder.map(s=>s.taylor), '#38bdf8', '#fbbf24');
  drawChart('cDemand', d.ladder.map(s=>s.exact), d.ladder.map(s=>s.demand), null, '#34d399', null);
}
function drawChart(id, xs, ys1, ys2, c1, c2){
  const c = document.getElementById(id), ctx = c.getContext('2d');
  ctx.clearRect(0,0,c.width,c.height);
  const pad=28, w=c.width-2*pad, h=c.height-2*pad;
  const allY = ys2 ? ys1.concat(ys2) : ys1;
  const minX=Math.min(...xs), maxX=Math.max(...xs), minY=Math.min(...allY), maxY=Math.max(...allY);
  const tx = x => pad + ((x-minX)/(maxX-minX||1))*w;
  const ty = y => c.height - pad - ((y-minY)/(maxY-minY||1))*h;
  ctx.strokeStyle='#1e293b'; ctx.lineWidth=1;
  ctx.beginPath(); ctx.moveTo(pad,pad); ctx.lineTo(pad,c.height-pad); ctx.lineTo(c.width-pad,c.height-pad); ctx.stroke();
  const plot=(ys,col)=>{ctx.strokeStyle=col;ctx.lineWidth=2;ctx.beginPath();xs.forEach((x,i)=>{i?ctx.lineTo(tx(x),ty(ys[i])):ctx.moveTo(tx(x),ty(ys[i]));});ctx.stroke();};
  plot(ys1,c1); if(ys2) plot(ys2,c2);
}
async function runBenchmark(){
  document.getElementById('benchBox').textContent = 'Running 10,000-bond benchmark...';
  const r = await fetch('/api/benchmark',{method:'POST'});
  const b = await r.json();
  document.getElementById('benchBox').innerHTML =
    `<b>Exact BigDecimal:</b> ${b.exact.throughput.toLocaleString()} bonds/s (p50 ${b.exact.p50}us, p99 ${b.exact.p99}us)<br>`+
    `<b>Fast Primitive:</b> ${b.fast.throughput.toLocaleString()} bonds/s (p50 ${b.fast.p50}us, p99 ${b.fast.p99}us) — <b style="color:var(--good)">${b.speedup}x faster</b>`;
}
init();
</script>
</body>
</html>
""";
    }
}
