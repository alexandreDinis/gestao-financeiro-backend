package com.gestao.financeiro.exception;

import lombok.Getter;

@Getter
public class ExternalProviderException extends RuntimeException {
    private final String errorCode;
    private final boolean consentimentoExpirado;

    public ExternalProviderException(String errorCode, String message, boolean consentimentoExpirado) {
        super(message);
        this.errorCode = errorCode;
        this.consentimentoExpirado = consentimentoExpirado;
    }

    public ExternalProviderException(String errorCode, String message) {
        this(errorCode, message, false);
    }
}
