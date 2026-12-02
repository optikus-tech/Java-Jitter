package school.sptech;

import com.github.britooo.looca.api.core.Looca;
import com.github.britooo.looca.api.group.rede.RedeInterface;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class Main {

    record Servidor(
            int id,
            String hostname,
            int idLatencia,
            int idJitter,
            int idPerda,
            int idSegundosPerdidos) {}

    record Monitor(String hostname, String alvo) {}

    static class Janela {
        int enviados = 0;
        int perdidos = 0;
        double somaLatencias = 0;
        int respostas = 0;
        double somaJitter = 0;
        int paresJitter = 0;
    }

    // Um destino de ping para cada servidor simulado.
    static final List<Monitor> MONITORES = List.of(
            new Monitor("srv-optikus-storage-01", "192.168.0.1"),
            new Monitor("srv-optikus-ia-01", "8.8.8.8"),
            new Monitor("srv-optikus-nvr-01", "1.1.1.1"),
            new Monitor("srv-optikus-stream-01", "www.baidu.com")
    );

    static final int FPS = 28;
    static final double BITS_POR_SEGUNDO = 6_000_000;
    static final double BYTES_POR_PACOTE = 1400;

    static final int TOTAL_PINGS = 10;
    static final int DURACAO_JANELA = 60;

    static final long JANELA_NANOS =
            TimeUnit.SECONDS.toNanos(DURACAO_JANELA);

    public static void main(String[] args) {

        var executor = Executors.newFixedThreadPool(MONITORES.size());

        for (Monitor monitor : MONITORES) {

            executor.execute(() -> {
                try {

                    monitorar(monitor);

                } catch (InterruptedException e) {

                    Thread.currentThread().interrupt();

                } catch (Exception e) {

                    System.err.println(
                            "[" + monitor.hostname() + "] Coletor encerrado: "
                                    + e.getMessage());
                }
            });
        }

        executor.shutdown();
    }

    static void monitorar(Monitor monitor) throws Exception {

        ConexaoBD conexaoBD = new ConexaoBD();

        try (Connection conexao =
                     conexaoBD.getBasicDataSource().getConnection()) {

            if (!conexao.isValid(2)) {
                System.out.println(
                        "[" + monitor.hostname() + "] Conexão inválida.");
                return;
            }

            System.out.println(
                    "[" + monitor.hostname() + "] Conexão realizada!");

        } catch (SQLException e) {

            System.out.println(
                    "[" + monitor.hostname() + "] Erro ao conectar: "
                            + e.getMessage());
            return;
        }

        JdbcTemplate jdbc = conexaoBD.getJdbcTemplate();
        Looca looca = new Looca();

        SimpleJdbcInsert insertCaptura = new SimpleJdbcInsert(jdbc)
                .withTableName("captura")
                .usingColumns("valor", "id_componente", "parametroId");

        double bytesPorFrame = BITS_POR_SEGUNDO / 8.0 / FPS;

        int pacotesPorFrame =
                (int) Math.ceil(bytesPorFrame / BYTES_POR_PACOTE);

        Map<Integer, Janela> janelas = new HashMap<>();

        long prazoJanela = System.nanoTime() + JANELA_NANOS;

        System.out.printf(
                "[%s] Destino do ping: %s%n",
                monitor.hostname(),
                monitor.alvo());

        List<Servidor> servidores = List.of();
        boolean atualizarServidores = true;

        while (true) {

            // Fecha somente a janela deste coletor.
            if (System.nanoTime() >= prazoJanela) {

                fecharJanela(
                        jdbc,
                        insertCaptura,
                        janelas,
                        pacotesPorFrame,
                        monitor.hostname());

                janelas.clear();
                atualizarServidores = true;

                do {
                    prazoJanela += JANELA_NANOS;
                } while (System.nanoTime() >= prazoJanela);

                continue;
            }

            // Cada coletor trabalha somente com o servidor correspondente.
            if (atualizarServidores) {
                servidores = buscarServidores(jdbc).stream()
                        .filter(s -> s.hostname().equals(monitor.hostname()))
                        .toList();
                atualizarServidores = false;
            }

            if (servidores.isEmpty()) {
                atualizarServidores = true;

                janelas.clear();
                Thread.sleep(1000);

                prazoJanela = System.nanoTime() + JANELA_NANOS;
                continue;
            }

            List<RedeInterface> interfaces =
                    looca.getRede().getGrupoDeInterfaces().getInterfaces();

            long recebidos = interfaces.stream()
                    .mapToLong(RedeInterface::getBytesRecebidos)
                    .max()
                    .orElse(0);

            long enviadosBytes = interfaces.stream()
                    .mapToLong(RedeInterface::getBytesEnviados)
                    .max()
                    .orElse(0);

            Jitter.ResultadoPing resultado;

            try {

                resultado = Jitter.obterLatenciasAte(
                        monitor.alvo(),
                        TOTAL_PINGS,
                        prazoJanela);

            } catch (IllegalStateException e) {

                System.out.printf(
                        "[%s] Janela descartada por falha de coleta: %s%n",
                        monitor.hostname(),
                        e.getMessage());

                janelas.clear();
                atualizarServidores = true;

                if (Thread.currentThread().isInterrupted()) {
                    return;
                }

                Thread.sleep(1000);

                prazoJanela = System.nanoTime() + JANELA_NANOS;
                continue;
            }

            List<Double> tempos = resultado.latencias();

            int pingsEnviados = resultado.enviados();
            int pacotesPerdidos = pingsEnviados - tempos.size();

            if (pingsEnviados == 0) {
                continue;
            }

            double perdaPercentual =
                    100.0 * pacotesPerdidos / pingsEnviados;

            Double latencia = tempos.isEmpty()
                    ? null
                    : Jitter.media(tempos);

            Double jitter = tempos.size() < 2
                    ? null
                    : Jitter.calcularJitter(tempos);

            System.out.printf(
                    "[%s] Bytes recebidos: %d | Bytes enviados: %d%n",
                    monitor.hostname(),
                    recebidos,
                    enviadosBytes);

            if (latencia != null) {

                System.out.printf(
                        "[%s] Latência média: %.2f ms%n",
                        monitor.hostname(),
                        latencia);

            } else {

                System.out.printf(
                        "[%s] Latência: sem resposta.%n",
                        monitor.hostname());
            }

            if (jitter != null) {

                System.out.printf(
                        "[%s] Jitter: %.2f ms%n",
                        monitor.hostname(),
                        jitter);

            } else {

                System.out.printf(
                        "[%s] Jitter: amostras insuficientes.%n",
                        monitor.hostname());
            }

            System.out.printf(
                    "[%s] Pacotes perdidos: %d de %d | Perda: %.2f%%%n",
                    monitor.hostname(),
                    pacotesPerdidos,
                    pingsEnviados,
                    perdaPercentual);

            for (Servidor s : servidores) {

                Janela janela = janelas.computeIfAbsent(
                        s.id(), k -> new Janela());

                janela.enviados += pingsEnviados;
                janela.perdidos += pacotesPerdidos;

                if (latencia != null) {
                    janela.somaLatencias += latencia * tempos.size();
                    janela.respostas += tempos.size();
                }

                if (jitter != null) {
                    int pares = tempos.size() - 1;
                    janela.somaJitter += jitter * pares;
                    janela.paresJitter += pares;
                }
            }

            long restante = prazoJanela - System.nanoTime();

            if (restante > 0) {

                TimeUnit.NANOSECONDS.sleep(
                        Math.min(
                                restante,
                                TimeUnit.SECONDS.toNanos(1)));
            }
        }
    }

    static void fecharJanela(
            JdbcTemplate jdbc,
            SimpleJdbcInsert insertCaptura,
            Map<Integer, Janela> janelas,
            int pacotesPorFrame,
            String hostname) {

        System.out.printf(
                "[%s] ===== FECHAMENTO DA JANELA =====%n",
                hostname);

        for (Servidor s : buscarServidores(jdbc)) {

            // Impede que este coletor grave a janela de outro servidor.
            if (!s.hostname().equals(hostname)) {
                continue;
            }

            Janela janela = janelas.get(s.id());

            if (janela == null || janela.enviados == 0) {

                System.out.printf(
                        "[%s] Janela sem amostras válidas. Não gravada.%n",
                        s.hostname());

                continue;
            }

            double taxaPerda =
                    (double) janela.perdidos / janela.enviados;

            double perdaFrame =
                    1 - Math.pow(1 - taxaPerda, pacotesPorFrame);

            double segundosPerdidos =
                    arredondar(DURACAO_JANELA * perdaFrame);

            System.out.printf(
                    "[%s] %d de %d pacotes perdidos | "
                            + "Segundos estimados perdidos: %.3f s%n",
                    s.hostname(),
                    janela.perdidos,
                    janela.enviados,
                    segundosPerdidos);

            try {

                if (gravar(
                        jdbc,
                        insertCaptura,
                        s.idSegundosPerdidos(),
                        segundosPerdidos)) {

                    System.out.printf(
                            "[%s] Janela inserida no banco.%n",
                            s.hostname());
                }

            } catch (Exception e) {

                System.out.println(
                        "Erro ao gravar janela de "
                                + s.hostname() + ": "
                                + e.getMessage());
            }

            if (janela.respostas > 0) {
                gravarMetrica(jdbc, insertCaptura, s.idLatencia(),
                        janela.somaLatencias / janela.respostas);
            }

            if (janela.paresJitter > 0) {
                gravarMetrica(jdbc, insertCaptura, s.idJitter(),
                        janela.somaJitter / janela.paresJitter);
            }

            gravarMetrica(jdbc, insertCaptura, s.idPerda(),
                    taxaPerda * 100.0);
        }
    }

    static void gravarMetrica(
            JdbcTemplate jdbc, SimpleJdbcInsert insert,
            int idComponente, double valor) {
        try {
            gravar(jdbc, insert, idComponente, valor);
        } catch (Exception e) {
            System.out.println("Erro ao gravar componente "
                    + idComponente + ": " + e.getMessage());
        }
    }

    static List<Servidor> buscarServidores(JdbcTemplate jdbc) {

        return jdbc.query("""
                SELECT
                    s.id,
                    s.hostname,
                    MAX(CASE
                        WHEN c.nome like 'Lat%'
                        THEN c.id END) AS id_latencia,
                    MAX(CASE
                        WHEN c.nome = 'Jitter'
                        THEN c.id END) AS id_jitter,
                    MAX(CASE
                        WHEN c.nome = 'Perda de Pacotes'
                        THEN c.id END) AS id_perda,
                    MAX(CASE
                        WHEN c.nome = 'Segundos Perdidos'
                        THEN c.id END) AS id_segundos
                FROM servidor s
                JOIN componente c
                    ON c.id_servidor = s.id
                    AND c.status = 'ATIVO'
                WHERE s.status <> 'MANUTENCAO'
                GROUP BY s.id, s.hostname
                HAVING id_latencia IS NOT NULL
                   AND id_jitter IS NOT NULL
                   AND id_perda IS NOT NULL
                   AND id_segundos IS NOT NULL;
                """,
                (rs, i) -> new Servidor(
                        rs.getInt("id"),
                        rs.getString("hostname"),
                        rs.getInt("id_latencia"),
                        rs.getInt("id_jitter"),
                        rs.getInt("id_perda"),
                        rs.getInt("id_segundos")));
    }

    static boolean gravar(
            JdbcTemplate jdbc,
            SimpleJdbcInsert insert,
            int idComponente,
            double valor) {

        double v = arredondar(valor);

        List<Integer> parametros = jdbc.queryForList("""
                SELECT id
                FROM parametro_limite
                WHERE id_componente = ?
                  AND ativo = 1
                  AND ? BETWEEN valor_minimo AND valor_maximo
                LIMIT 1
                """,
                Integer.class,
                idComponente,
                v);

        if (parametros.isEmpty()) {

            System.out.println(
                    "Sem parâmetro de limite para componente "
                            + idComponente + " e valor " + v);

            return false;
        }

        Map<String, Object> dados = new HashMap<>();

        dados.put("valor", v);
        dados.put("id_componente", idComponente);
        dados.put("parametroId", parametros.get(0));

        insert.execute(dados);
        return true;
    }

    static double arredondar(double valor) {
        return Math.round(valor * 1000.0) / 1000.0;
    }
}