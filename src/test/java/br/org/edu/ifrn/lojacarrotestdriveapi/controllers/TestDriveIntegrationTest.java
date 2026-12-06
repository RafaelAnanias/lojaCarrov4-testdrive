package br.org.edu.ifrn.lojacarrotestdriveapi.controllers;

import br.org.edu.ifrn.lojacarrotestdriveapi.repositories.TestDriveRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:testdrivedb;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
class TestDriveIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @Autowired
    private TestDriveRepository repository;

    @Autowired
    private TestDriveController controller;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private String dataFutura;
    private Authentication clienteAuth;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        repository.deleteAll();
        dataFutura = LocalDate.now().plusDays(1).toString();
        clienteAuth = new UsernamePasswordAuthenticationToken(
                10L, null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE")));

        // Simula apenas a resposta da API de Carros (8080) para o teste rodar isolado
        RestTemplate restTemplateMock = mock(RestTemplate.class);
        when(restTemplateMock.getForObject("http://localhost:8080/carro/1", Map.class))
                .thenReturn(Map.of("marca", "Toyota", "modelo", "Corolla", "situacao", "DISPONIVEL", "ativo", true));
        ReflectionTestUtils.setField(controller, "restTemplate", restTemplateMock);
    }

    @Test
    void deveBloquearAcessoSemAutenticacao() throws Exception {
        mockMvc.perform(get("/testdrive/meus"))
                .andExpect(status().isForbidden());
    }

    @Test
    void deveAgendarEBloquearTentativaEmHorarioOcupado() throws Exception {
        String primeiroJson = String.format("""
                {
                  "idCarro": 1,
                  "nomeCliente": "Rafael",
                  "dataAgendamento": "%s 14:00"
                }
                """, dataFutura);

        mockMvc.perform(post("/testdrive/agendar")
                        .with(authentication(clienteAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(primeiroJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.situacao").value("CONFIRMADO"))
                .andExpect(jsonPath("$.nomeVeiculo").value("Toyota Corolla"));

        // Tenta agendar às 14:15 (dentro dos 30 min do agendamento das 14:00)
        String conflitoJson = String.format("""
                {
                  "idCarro": 1,
                  "nomeCliente": "Outro Cliente",
                  "dataAgendamento": "%s 14:15"
                }
                """, dataFutura);

        mockMvc.perform(post("/testdrive/agendar")
                        .with(authentication(clienteAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(conflitoJson))
                .andExpect(status().isConflict());
    }

    @Test
    void deveCancelarAgendamentoELiberarHorario() throws Exception {
        String agendamentoJson = String.format("""
                {
                  "idCarro": 1,
                  "nomeCliente": "Rafael",
                  "dataAgendamento": "%s 10:00"
                }
                """, dataFutura);

        MvcResult result = mockMvc.perform(post("/testdrive/agendar")
                        .with(authentication(clienteAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(agendamentoJson))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        Long idAgendamento = json.get("id").asLong();

        // Cancela o agendamento no banco H2
        mockMvc.perform(delete("/testdrive/" + idAgendamento)
                        .with(authentication(clienteAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.situacao").value("CANCELADO"));

        // Confirma que o horário 10:00 voltou a ficar disponível (índice 4: 08:00, 08:30, 09:00, 09:30, 10:00)
        mockMvc.perform(get("/testdrive/horarios-disponiveis")
                        .with(authentication(clienteAuth))
                        .param("idCarro", "1")
                        .param("data", dataFutura))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[4].horario").value("10:00"))
                .andExpect(jsonPath("$[4].disponivel").value(true));
    }
}