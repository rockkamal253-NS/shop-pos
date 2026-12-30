package com.example.shoppos.report;

import com.example.shoppos.day.DayClosingRepository;
import com.example.shoppos.day.DayClosing;
import com.example.shoppos.day.BusinessDays;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
import com.example.shoppos.sale.SaleRepository;
import com.example.shoppos.sale.SaleReturn;
import com.example.shoppos.sale.SaleReturnRepository;
import com.example.shoppos.user.User;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class DayClosingService {

    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private final SaleRepository sales;
    private final SaleReturnRepository saleReturns;
    private final DayClosingRepository dayClosings;
    private final BusinessDays days;
    private final Clock clock;

    public DayClosingService(SaleRepository sales,
                             SaleReturnRepository saleReturns,
                             DayClosingRepository dayClosings,
                             BusinessDays days,
                             Clock clock) {
        this.sales = sales;
        this.saleReturns = saleReturns;
        this.dayClosings = dayClosings;
        this.days = days;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public DaySummary day(LocalDate date) {
        LocalDate today = LocalDate.now(clock);
        LocalDate effectiveDate = date != null ? date : today;

        if (effectiveDate.isAfter(today)) {
            return new DaySummary(
                    effectiveDate,
                    true,
                    0L,
                    0L,
                    ZERO_MONEY,
                    ZERO_MONEY,
                    ZERO_MONEY,
                    ZERO_MONEY,
                    List.of(),
                    List.of(),
                    List.of(),
                    null,
                    false
            );
        }

        LiveFigures live = computeLiveFigures(effectiveDate);
        LocalDateTime start = effectiveDate.atStartOfDay();
        LocalDateTime end = effectiveDate.plusDays(1).atStartOfDay();
        List<CashierRow> cashiers = sales.summarizeCashierSalesBetween(start, end).stream()
                .map(row -> new CashierRow(
                        row.getCashierId(),
                        row.getDisplayName(),
                        row.getSaleCount(),
                        money(row.getCashTotal()),
                        money(row.getCardTotal())
                ))
                .toList();
        List<Sale> voids = sales.findVoidedBetween(start, end);
        List<SaleReturn> returns = saleReturns.findBetween(start, end);
        DayClosing closing = dayClosings.findByBusinessDate(effectiveDate).orElse(null);

        boolean changedAfterClosing = closing != null && hasChangedAfterClosing(closing, live);

        return new DaySummary(
                effectiveDate,
                false,
                live.saleCount(),
                live.voidCount(),
                live.cashSales(),
                live.cashRefunds(),
                live.cardSales(),
                live.cardRefunds(),
                cashiers,
                voids,
                returns,
                closing,
                changedAfterClosing
        );
    }

    @Transactional
    public DayClosing close(LocalDate date, BigDecimal openingFloat, BigDecimal countedCash, User admin) {
        LocalDate today = LocalDate.now(clock);
        LocalDate effectiveDate = date != null ? date : today;

        if (effectiveDate.isAfter(today)) {
            throw new BusinessRuleException("You cannot close a day that has not started yet.");
        }
        days.startClosing();
        if (days.isClosed(effectiveDate)) {
            throw new BusinessRuleException("This day is already closed.");
        }

        LiveFigures live = computeLiveFigures(effectiveDate);
        BigDecimal normalizedFloat = money(openingFloat);
        BigDecimal normalizedCounted = money(countedCash);
        BigDecimal expectedCash = normalizedFloat
                .add(live.cashSales())
                .subtract(live.cashRefunds())
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal cashDifference = normalizedCounted
                .subtract(expectedCash)
                .setScale(2, RoundingMode.HALF_UP);

        DayClosing closing = new DayClosing(
                effectiveDate,
                live.saleCount(),
                live.voidCount(),
                live.cashSales(),
                live.cashRefunds(),
                live.cardSales(),
                live.cardRefunds(),
                normalizedFloat,
                expectedCash,
                normalizedCounted,
                cashDifference,
                admin,
                LocalDateTime.now(clock)
        );

        try {
            return dayClosings.saveAndFlush(closing);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessRuleException("This day is already closed.");
        }
    }

    private LiveFigures computeLiveFigures(LocalDate date) {
        LocalDateTime start = date.atStartOfDay();
        LocalDateTime end = date.plusDays(1).atStartOfDay();

        long saleCount = 0L;
        BigDecimal cashSales = ZERO_MONEY;
        BigDecimal cardSales = ZERO_MONEY;
        for (SaleRepository.PaymentMethodSummary row : sales.summarizeSalesByPaymentMethodBetween(start, end)) {
            saleCount += row.getSaleCount();
            if (row.getPaymentMethod() == PaymentMethod.CASH) {
                cashSales = money(row.getTotal());
            } else if (row.getPaymentMethod() == PaymentMethod.CARD) {
                cardSales = money(row.getTotal());
            }
        }

        long voidCount = 0L;
        BigDecimal cashRefunds = ZERO_MONEY;
        BigDecimal cardRefunds = ZERO_MONEY;
        for (SaleRepository.PaymentMethodSummary row : sales.summarizeVoidsByPaymentMethodBetween(start, end)) {
            voidCount += row.getSaleCount();
            if (row.getPaymentMethod() == PaymentMethod.CASH) {
                cashRefunds = cashRefunds.add(money(row.getTotal()));
            } else if (row.getPaymentMethod() == PaymentMethod.CARD) {
                cardRefunds = cardRefunds.add(money(row.getTotal()));
            }
        }
        for (SaleReturnRepository.PaymentMethodRefundSummary row :
                saleReturns.summarizeByPaymentMethodBetween(start, end)) {
            if (row.getPaymentMethod() == PaymentMethod.CASH) {
                cashRefunds = cashRefunds.add(money(row.getTotal()));
            } else if (row.getPaymentMethod() == PaymentMethod.CARD) {
                cardRefunds = cardRefunds.add(money(row.getTotal()));
            }
        }
        cashRefunds = cashRefunds.setScale(2, RoundingMode.HALF_UP);
        cardRefunds = cardRefunds.setScale(2, RoundingMode.HALF_UP);

        return new LiveFigures(saleCount, voidCount, cashSales, cashRefunds, cardSales, cardRefunds);
    }

    private static boolean hasChangedAfterClosing(DayClosing closing, LiveFigures live) {
        return closing.getSaleCount() != live.saleCount()
                || closing.getVoidCount() != live.voidCount()
                || closing.getCashSales().compareTo(live.cashSales()) != 0
                || closing.getCashRefunds().compareTo(live.cashRefunds()) != 0
                || closing.getCardSales().compareTo(live.cardSales()) != 0
                || closing.getCardRefunds().compareTo(live.cardRefunds()) != 0;
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? ZERO_MONEY : value.setScale(2, RoundingMode.HALF_UP);
    }

    private record LiveFigures(
            long saleCount,
            long voidCount,
            BigDecimal cashSales,
            BigDecimal cashRefunds,
            BigDecimal cardSales,
            BigDecimal cardRefunds
    ) {
    }

    public record DaySummary(
            LocalDate date,
            boolean future,
            long saleCount,
            long voidCount,
            BigDecimal cashSales,
            BigDecimal cashRefunds,
            BigDecimal cardSales,
            BigDecimal cardRefunds,
            List<CashierRow> cashiers,
            List<Sale> voids,
            List<SaleReturn> returns,
            DayClosing closing,
            boolean changedAfterClosing
    ) {
        public BigDecimal netCash() {
            return cashSales.subtract(cashRefunds);
        }

        public BigDecimal netCard() {
            return cardSales.subtract(cardRefunds);
        }
    }

    public record CashierRow(
            Long cashierId,
            String displayName,
            long saleCount,
            BigDecimal cashTotal,
            BigDecimal cardTotal
    ) {
    }
}
