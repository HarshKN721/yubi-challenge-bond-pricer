package com.yubi.pricing.engine;

import com.yubi.pricing.model.BondTermSheet;
import com.yubi.pricing.model.BusinessDayConvention;
import com.yubi.pricing.model.DayCountConvention;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads dynamic bond term sheets and market yield quotes from CSV files.
 * Schema: bondId,faceValue,couponRate,frequency,issueDate,maturityDate,dayCount,businessDay,baseDemand,elasticityK,settlementDate,marketYield
 */
public final class CsvMarketLoader {

    public record MarketEntry(BondTermSheet bond, LocalDate settlementDate, BigDecimal marketYield) {}

    private CsvMarketLoader() {}

    public static List<MarketEntry> load(Path csvPath) throws IOException {
        List<String> lines = Files.readAllLines(csvPath);
        List<MarketEntry> entries = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty() || line.startsWith("#") || (i == 0 && line.startsWith("bondId"))) {
                continue;
            }
            String[] cols = line.split(",");
            if (cols.length < 12) {
                throw new IllegalArgumentException("Invalid CSV row at line " + (i + 1) + ": " + line);
            }
            BondTermSheet bond = new BondTermSheet(
                    cols[0].trim(),
                    new BigDecimal(cols[1].trim()),
                    new BigDecimal(cols[2].trim()),
                    Integer.parseInt(cols[3].trim()),
                    LocalDate.parse(cols[4].trim()),
                    LocalDate.parse(cols[5].trim()),
                    DayCountConvention.valueOf(cols[6].trim()),
                    BusinessDayConvention.valueOf(cols[7].trim()),
                    new BigDecimal(cols[8].trim()),
                    new BigDecimal(cols[9].trim())
            );
            LocalDate settlement = LocalDate.parse(cols[10].trim());
            BigDecimal yield = new BigDecimal(cols[11].trim());
            entries.add(new MarketEntry(bond, settlement, yield));
        }
        return entries;
    }
}
