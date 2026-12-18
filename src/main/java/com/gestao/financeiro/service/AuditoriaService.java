package com.gestao.financeiro.service;

import com.gestao.financeiro.config.TenantContext;
import com.gestao.financeiro.entity.EventoAuditoria;
import com.gestao.financeiro.repository.EventoAuditoriaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuditoriaService {

    private final EventoAuditoriaRepository auditoriaRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void registrar(String tipo, String origem, String referenciaTipo, Long referenciaId, String detalheCurto) {
        registrarComAssistente(tipo, origem, null, referenciaTipo, referenciaId, detalheCurto);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void registrarComAssistente(
            String tipo,
            String origem,
            Long tokenAssistenteId,
            String referenciaTipo,
            Long referenciaId,
            String detalheCurto
    ) {
        Long tenantId = TenantContext.getTenantId();
        if (tenantId == null) return;

        EventoAuditoria ev = EventoAuditoria.builder()
                .tipo(tipo)
                .tokenAssistenteId(tokenAssistenteId)
                .origem(origem != null ? origem : "USUARIO")
                .referenciaTipo(referenciaTipo)
                .referenciaId(referenciaId)
                .detalheCurto(detalheCurto != null && detalheCurto.length() > 255
                        ? detalheCurto.substring(0, 255)
                        : detalheCurto)
                .build();
        ev.setTenantId(tenantId);
        auditoriaRepository.save(ev);
    }
}
