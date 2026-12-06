package br.org.edu.ifrn.lojacarrotestdriveapi.controllers;

import br.org.edu.ifrn.lojacarrotestdriveapi.mensageria.EnviarLog;
import br.org.edu.ifrn.lojacarrotestdriveapi.models.TestDrive;
import br.org.edu.ifrn.lojacarrotestdriveapi.repositories.TestDriveRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@RestController
@RequestMapping("/testdrive")
@CrossOrigin(origins = "*")
public class TestDriveController {

    private static final int DURACAO_MINUTOS = 30;
    private static final LocalTime ABERTURA = LocalTime.of(8, 0);
    private static final LocalTime FECHAMENTO = LocalTime.of(18, 0);

    @Autowired
    private TestDriveRepository repository;

    private final RestTemplate restTemplate = new RestTemplate();

    @PostMapping("/agendar")
    public synchronized ResponseEntity<?> agendar(@RequestBody TestDrive testDrive, Authentication auth) {
        if (testDrive.getIdCarro() == null || testDrive.getDataAgendamento() == null) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Veículo e data/hora são obrigatórios."));
        }

        LocalDateTime inicio;
        try {
            inicio = parseDataHora(testDrive.getDataAgendamento());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Formato de data/hora inválido."));
        }

        LocalDateTime fim = inicio.plusMinutes(DURACAO_MINUTOS);

        if (inicio.isBefore(LocalDateTime.now())) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Não é permitido agendar em datas ou horários passados."));
        }

        LocalTime horaInicio = inicio.toLocalTime();
        LocalTime horaFim = fim.toLocalTime();
        if (horaInicio.isBefore(ABERTURA) || horaFim.isAfter(FECHAMENTO) || !inicio.toLocalDate().equals(fim.toLocalDate())) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Agendamentos permitidos apenas entre 08:00 e 18:00 (último horário: 17:30)."));
        }

        String nomeVeiculo;
        try {
            Map<?, ?> carro = restTemplate.getForObject(
                    "http://localhost:8080/carro/" + testDrive.getIdCarro(), Map.class);

            if (carro == null || !"DISPONIVEL".equalsIgnoreCase(String.valueOf(carro.get("situacao")))
                    || Boolean.FALSE.equals(carro.get("ativo"))) {
                return ResponseEntity.badRequest().body(Map.of("erro", "Este veículo está vendido ou inativo e não pode ser agendado."));
            }
            nomeVeiculo = carro.get("marca") + " " + carro.get("modelo");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Veículo não encontrado ou API de Carros (8080) indisponível."));
        }

        List<TestDrive> agendamentosDoCarro = repository.findByIdCarro(testDrive.getIdCarro());
        if (existeConflito(agendamentosDoCarro, inicio, fim)) {
            return ResponseEntity.status(409).body(Map.of("erro", "Horário indisponível: este veículo já possui um test drive conflitante."));
        }

        Long idLogado = (Long) auth.getPrincipal();
        testDrive.setIdUsuario(idLogado);
        testDrive.setNomeVeiculo(nomeVeiculo);
        testDrive.setSituacao("CONFIRMADO");
        testDrive.setDataAgendamento(inicio.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));

        TestDrive salvo = repository.save(testDrive);

        String cargo = (auth.getAuthorities() != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) ? "ADMIN" : "CLIENTE";

        EnviarLog.enviar(
                "Usuario ID " + idLogado,
                cargo,
                "AGENDAR_TESTDRIVE",
                salvo.getNomeVeiculo() + " (Carro ID " + salvo.getIdCarro() + ") em " + salvo.getDataAgendamento(),
                "CONFIRMADO"
        );

        return ResponseEntity.ok(salvo);
    }

    @GetMapping("/horarios-disponiveis")
    public ResponseEntity<?> horariosDisponiveis(@RequestParam Long idCarro, @RequestParam String data) {
        LocalDate dataEscolhida;
        try {
            dataEscolhida = LocalDate.parse(data);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Data inválida. Use YYYY-MM-DD."));
        }

        List<TestDrive> agendamentosDoCarro = repository.findByIdCarro(idCarro);
        List horarios = new ArrayList<>();
        LocalDateTime agora = LocalDateTime.now();

        for (LocalTime hora = ABERTURA; !hora.plusMinutes(DURACAO_MINUTOS).isAfter(FECHAMENTO); hora = hora.plusMinutes(DURACAO_MINUTOS)) {
            LocalDateTime slotInicio = LocalDateTime.of(dataEscolhida, hora);
            LocalDateTime slotFim = slotInicio.plusMinutes(DURACAO_MINUTOS);

            boolean passado = slotInicio.isBefore(agora);
            boolean ocupado = existeConflito(agendamentosDoCarro, slotInicio, slotFim);

            Map<String, Object> item = new HashMap<>();
            item.put("horario", hora.format(DateTimeFormatter.ofPattern("HH:mm")));
            item.put("disponivel", !passado && !ocupado);
            horarios.add(item);
        }

        return ResponseEntity.ok(horarios);
    }

    @GetMapping("/meus")
    public ResponseEntity<List<TestDrive>> meusAgendamentos(Authentication auth) {
        Long idLogado = (Long) auth.getPrincipal();
        return ResponseEntity.ok(repository.findByIdUsuario(idLogado));
    }

    @GetMapping("/todos")
    public ResponseEntity<List<TestDrive>> todosAgendamentos(
            @RequestParam(required = false) String data,
            @RequestParam(required = false) Long idCarro) {

        List<TestDrive> lista = repository.findAll().stream()
                .filter(td -> data == null || data.isBlank()
                        || (td.getDataAgendamento() != null && td.getDataAgendamento().startsWith(data)))
                .filter(td -> idCarro == null || idCarro.equals(td.getIdCarro()))
                .toList();

        return ResponseEntity.ok(lista);
    }

    @PatchMapping("/{id}/situacao")
    public ResponseEntity<?> alterarSituacao(@PathVariable Long id, @RequestParam String situacao, Authentication auth) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));

        if (!isAdmin) {
            return ResponseEntity.status(403).body(Map.of("erro", "Apenas administradores podem alterar a situação."));
        }

        String novaSituacao = situacao.toUpperCase();
        if (!List.of("CONFIRMADO", "CANCELADO", "REALIZADO").contains(novaSituacao)) {
            return ResponseEntity.badRequest().body(Map.of("erro", "Situação inválida."));
        }

        TestDrive td = repository.findById(id).orElse(null);
        if (td == null) {
            return ResponseEntity.notFound().build();
        }

        td.setSituacao(novaSituacao);
        TestDrive salvo = repository.save(td);

        EnviarLog.enviar(
                "Admin ID " + String.valueOf(auth.getPrincipal()),
                "ADMIN",
                "ALTERAR_SITUACAO_TESTDRIVE",
                "Agendamento ID " + salvo.getId() + " (" + salvo.getNomeVeiculo() + ")",
                novaSituacao
        );

        return ResponseEntity.ok(salvo);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> cancelar(@PathVariable Long id, Authentication auth) {
        Long idLogado = (Long) auth.getPrincipal();
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));

        TestDrive td = repository.findById(id).orElse(null);
        if (td == null) {
            return ResponseEntity.notFound().build();
        }

        if (!isAdmin && !idLogado.equals(td.getIdUsuario())) {
            return ResponseEntity.status(403).body(Map.of("erro", "Você não pode cancelar agendamentos de outro usuário."));
        }

        if (!isAdmin) {
            LocalDateTime dataAgendada = parseDataHora(td.getDataAgendamento());
            if (dataAgendada.isBefore(LocalDateTime.now())) {
                return ResponseEntity.badRequest().body(Map.of("erro", "Só é possível cancelar agendamentos futuros."));
            }
        }

        td.setSituacao("CANCELADO");
        repository.save(td);

        EnviarLog.enviar(
                "Usuario ID " + idLogado,
                isAdmin ? "ADMIN" : "CLIENTE",
                "CANCELAR_TESTDRIVE",
                "Agendamento ID " + td.getId() + " (" + td.getNomeVeiculo() + ")",
                "CANCELADO"
        );

        return ResponseEntity.ok(td);
    }

    private LocalDateTime parseDataHora(String texto) {
        return LocalDateTime.parse(texto.trim().replace(" ", "T"));
    }

    private boolean existeConflito(List<TestDrive> agendamentos, LocalDateTime novoInicio, LocalDateTime novoFim) {
        for (TestDrive td : agendamentos) {
            if (td.getDataAgendamento() == null || "CANCELADO".equalsIgnoreCase(td.getSituacao())) {
                continue;
            }
            try {
                LocalDateTime existenteInicio = parseDataHora(td.getDataAgendamento());
                LocalDateTime existenteFim = existenteInicio.plusMinutes(DURACAO_MINUTOS);
                if (novoInicio.isBefore(existenteFim) && novoFim.isAfter(existenteInicio)) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }
}