package br.org.edu.ifrn.lojacarrotestdriveapi.mensageria;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Component
public class EnviarLog {

    private static final String QUEUE_NAME = "fila_logs";
    private static final ObjectMapper objectMapper = new ObjectMapper();

    private static String rabbitHost = "localhost";
    private static int rabbitPort = 5672;
    private static String rabbitUser = "aluno";
    private static String rabbitPass = "12345";

    @Value("${spring.rabbitmq.host:localhost}")
    public void setRabbitHost(String host) {
        EnviarLog.rabbitHost = host;
    }

    @Value("${spring.rabbitmq.port:5672}")
    public void setRabbitPort(int port) {
        EnviarLog.rabbitPort = port;
    }

    @Value("${spring.rabbitmq.username:aluno}")
    public void setRabbitUser(String user) {
        EnviarLog.rabbitUser = user;
    }

    @Value("${spring.rabbitmq.password:12345}")
    public void setRabbitPass(String pass) {
        EnviarLog.rabbitPass = pass;
    }

    public static void enviar(String quemFez, String cargo, String acao, String afetado, String resultado) {
        try {
            ConnectionFactory factory = new ConnectionFactory();
            factory.setHost(rabbitHost);
            factory.setPort(rabbitPort);
            factory.setUsername(rabbitUser);
            factory.setPassword(rabbitPass);
            factory.setConnectionTimeout(2000);

            Map<String, Object> payload = new HashMap<>();
            payload.put("quemFez", quemFez);
            payload.put("cargo", cargo);
            payload.put("acao", acao);
            payload.put("afetado", afetado);
            payload.put("resultado", resultado);
            payload.put("dataHora", LocalDateTime.now().toString());

            try (Connection connection = factory.newConnection(); Channel channel = connection.createChannel()) {
                channel.queueDeclare(QUEUE_NAME, true, false, false, null);
                String json = objectMapper.writeValueAsString(payload);
                channel.basicPublish("", QUEUE_NAME, null, json.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            System.out.println("Aviso RabbitMQ (log não enviado): " + e.getMessage());
        }
    }
}