package school.sptech;

import org.apache.commons.dbcp2.BasicDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

public class ConexaoBD {

    private final JdbcTemplate jdbcTemplate;
    private final BasicDataSource basicDataSource;

    public ConexaoBD() {
        BasicDataSource basicDataSource = new BasicDataSource();
        basicDataSource.setUrl("jdbc:mysql://52.71.93.6:3306/optikus");
        basicDataSource.setUsername("root");
        basicDataSource.setPassword("8650cc04f0673eec5039bff852aeb1b0d12e493297b97636");
//      Esta senha já foi alterada e não é mais a mesma do banco de dados.
//      Se for utilizar este código entre em contato com o Lucas para pegar a senha atualizada.

        this.basicDataSource = basicDataSource;
        this.jdbcTemplate = new JdbcTemplate(basicDataSource);
    }

    public BasicDataSource getBasicDataSource() {
        return basicDataSource;
    }

    public JdbcTemplate getJdbcTemplate() {
        return jdbcTemplate;
    }
}
