package br.org.edu.ifrn.lojacarrotestdriveapi.controllers;

import br.org.edu.ifrn.lojacarrotestdriveapi.models.TestDrive;
import br.org.edu.ifrn.lojacarrotestdriveapi.repositories.TestDriveRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TestDriveControllerTest {

    @Mock
    private TestDriveRepository repository;

    @Mock
    private RestTemplate restTemplate;

    @Mock
    private Authentication auth;

    @InjectMocks
    private TestDriveController controller;

    private String dataFutura;

    @BeforeEach
    void setUp() {
        // Injeta o RestTemplate mockado para não depender da API de carros (8080) rodando
        ReflectionTestUtils.setField(controller, "restTemplate", restTemplate);
        dataFutura = LocalDate.now().plusDays(1).toString();
    }

    @Test
    void deveAgendarTestDriveComSucesso() {
        TestDrive novo = new TestDrive();
        novo.setIdCarro(1L);
        novo.setNomeCliente("Rafael");
        novo.setDataAgendamento(dataFutura + " 14:00");

        when(restTemplate.getForObject("http://localhost:8080/carro/1", Map.class))
                .thenReturn(Map.of("marca", "Toyota", "modelo", "Corolla", "situacao", "DISPONIVEL", "ativo", true));
        when(repository.findByIdCarro(1L)).thenReturn(Collections.emptyList());
        when(auth.getPrincipal()).thenReturn(10L);
        when(repository.save(any(TestDrive.class))).thenAnswer(inv -> inv.getArgument(0));

        ResponseEntity<?> resposta = controller.agendar(novo, auth);

        assertEquals(HttpStatus.OK, resposta.getStatusCode());
        TestDrive salvo = (TestDrive) resposta.getBody();
        assertNotNull(salvo);
        assertEquals("CONFIRMADO", salvo.getSituacao());
        assertEquals("Toyota Corolla", salvo.getNomeVeiculo());
        assertEquals(10L, salvo.getIdUsuario());
    }

    @Test
    void naoDevePermitirAgendamentoEmHorarioOcupado() {
        TestDrive existente = new TestDrive();
        existente.setIdCarro(1L);
        existente.setDataAgendamento(dataFutura + " 14:00");
        existente.setSituacao("CONFIRMADO");

        // Tentativa às 14:15 (conflita com o intervalo 14:00 - 14:30)
        TestDrive novo = new TestDrive();
        novo.setIdCarro(1L);
        novo.setDataAgendamento(dataFutura + " 14:15");

        when(restTemplate.getForObject("http://localhost:8080/carro/1", Map.class))
                .thenReturn(Map.of("marca", "Toyota", "modelo", "Corolla", "situacao", "DISPONIVEL", "ativo", true));
        when(repository.findByIdCarro(1L)).thenReturn(List.of(existente));

        ResponseEntity<?> resposta = controller.agendar(novo, auth);

        assertEquals(HttpStatus.CONFLICT, resposta.getStatusCode());
        verify(repository, never()).save(any());
    }

    @Test
    void naoDevePermitirAgendamentoEmDataPassadaOuForaDoHorarioComercial() {
        TestDrive passado = new TestDrive();
        passado.setIdCarro(1L);
        passado.setDataAgendamento("2020-01-01 10:00");

        ResponseEntity<?> respostaPassado = controller.agendar(passado, auth);
        assertEquals(HttpStatus.BAD_REQUEST, respostaPassado.getStatusCode());

        TestDrive foraHorario = new TestDrive();
        foraHorario.setIdCarro(1L);
        foraHorario.setDataAgendamento(dataFutura + " 19:00");

        ResponseEntity<?> respostaForaHorario = controller.agendar(foraHorario, auth);
        assertEquals(HttpStatus.BAD_REQUEST, respostaForaHorario.getStatusCode());
    }

    @Test
    void naoDevePermitirAgendamentoDeVeiculoVendido() {
        TestDrive novo = new TestDrive();
        novo.setIdCarro(2L);
        novo.setDataAgendamento(dataFutura + " 10:00");

        when(restTemplate.getForObject("http://localhost:8080/carro/2", Map.class))
                .thenReturn(Map.of("marca", "Honda", "modelo", "Civic", "situacao", "VENDIDO", "ativo", true));

        ResponseEntity<?> resposta = controller.agendar(novo, auth);

        assertEquals(HttpStatus.BAD_REQUEST, resposta.getStatusCode());
        verify(repository, never()).save(any());
    }

    @Test
    void deveCancelarAgendamentoFuturoDoProprioUsuario() {
        TestDrive existente = new TestDrive();
        existente.setId(5L);
        existente.setIdUsuario(10L);
        existente.setDataAgendamento(dataFutura + " 15:00");
        existente.setSituacao("CONFIRMADO");

        when(auth.getPrincipal()).thenReturn(10L);
        doReturn(List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))).when(auth).getAuthorities();
        when(repository.findById(5L)).thenReturn(Optional.of(existente));

        ResponseEntity<?> resposta = controller.cancelar(5L, auth);

        assertEquals(HttpStatus.OK, resposta.getStatusCode());
        assertEquals("CANCELADO", existente.getSituacao());
        verify(repository).save(existente);
    }

    @Test
    void naoDevePermitirCancelarAgendamentoDeOutroUsuario() {
        TestDrive existente = new TestDrive();
        existente.setId(5L);
        existente.setIdUsuario(99L); // Outro cliente
        existente.setDataAgendamento(dataFutura + " 15:00");

        when(auth.getPrincipal()).thenReturn(10L);
        doReturn(List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))).when(auth).getAuthorities();
        when(repository.findById(5L)).thenReturn(Optional.of(existente));

        ResponseEntity<?> resposta = controller.cancelar(5L, auth);

        assertEquals(HttpStatus.FORBIDDEN, resposta.getStatusCode());
        verify(repository, never()).save(any());
    }
}