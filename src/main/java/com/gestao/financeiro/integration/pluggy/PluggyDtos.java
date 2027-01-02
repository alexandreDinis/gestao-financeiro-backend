package com.gestao.financeiro.integration.pluggy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public final class PluggyDtos {
    private PluggyDtos() {}

    public record PluggyItem(
            String id,
            String instituicaoNome,
            String instituicaoLogoUrl,
            String status,
            String executionStatus,
            LocalDateTime consentExpiresAt,
            String errorCode,
            String errorMessage
    ) {}

    public record PluggyAccount(
            String id,
            String type,      // BANK, CREDIT, INVESTMENT
            String subtype,
            String name,
            String number,
            String currencyCode
    ) {}

    public record PluggyTransaction(
            String id,
            LocalDate date,
            String description,
            BigDecimal amount,
            String type,      // DEBIT, CREDIT
            String status,    // POSTED, PENDING
            String category,
            Integer installmentNumber,
            Integer totalInstallments,
            BigDecimal totalAmount
    ) {}

    public record PluggyInvestment(
            String id,
            String code,
            String name,
            String type,          // EQUITY, FIXED_INCOME, MUTUAL_FUND, ETF, SECURITY, COE
            String subtype,       // STOCK, REAL_ESTATE_FUND, CDB, LCI, LCA, TREASURY
            String issuer,
            String rateType,      // CDI, IPCA, SELIC, PRE
            BigDecimal rate,
            LocalDate dueDate,
            BigDecimal quantity,
            BigDecimal value,
            BigDecimal balance,
            String currencyCode
    ) {}
}
