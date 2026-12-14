-- Financeiro: perfil proprio (sem acesso a dados clinicos). Convenios, tabela de precos por
-- procedimento (particular e por convenio, com coparticipacao), materiais e custo de consumo,
-- contas a receber e a pagar, folha (CLT e repasse de medicos PJ) e painel.
-- Nomes de convenios sao ficticios.

CREATE TABLE IF NOT EXISTS `convenios` (
    `id_convenio` INT AUTO_INCREMENT PRIMARY KEY,
    `nome` VARCHAR(120) NOT NULL,
    `registro_ans` VARCHAR(10) DEFAULT NULL,
    `cnpj` CHAR(14) DEFAULT NULL,
    `prazo_pagamento_dias` SMALLINT NOT NULL DEFAULT 30 COMMENT 'Dias entre o atendimento e o repasse do convenio',
    `ativo` TINYINT NOT NULL DEFAULT 1,
    `criado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_convenio_nome` (`nome`),
    CONSTRAINT `chk_convenio_prazo` CHECK (`prazo_pagamento_dias` BETWEEN 0 AND 180)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE `pacientes`
    ADD COLUMN IF NOT EXISTS `id_convenio` INT DEFAULT NULL COMMENT 'Convenio do paciente; NULL = particular',
    ADD COLUMN IF NOT EXISTS `numero_carteirinha` VARCHAR(30) DEFAULT NULL;
ALTER TABLE `pacientes`
    ADD CONSTRAINT `fk_paciente_convenio` FOREIGN KEY (`id_convenio`) REFERENCES `convenios` (`id_convenio`) ON DELETE RESTRICT;

-- consulta: id_referencia = especialidade; exame: tipo de exame; vacina: vacina.
-- id_convenio NULL = preco particular.
CREATE TABLE IF NOT EXISTS `precos` (
    `id_preco` INT AUTO_INCREMENT PRIMARY KEY,
    `tipo` ENUM('consulta', 'exame', 'vacina') NOT NULL,
    `id_referencia` INT NOT NULL,
    `id_convenio` INT DEFAULT NULL,
    `convenio_chave` INT AS (COALESCE(`id_convenio`, 0)) STORED,
    `valor` DECIMAL(10,2) NOT NULL,
    `coparticipacao_pct` DECIMAL(5,2) NOT NULL DEFAULT 0 COMMENT 'Parte paga pelo paciente no convenio',
    `atualizado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `atualizado_por` INT DEFAULT NULL,
    UNIQUE KEY `uk_preco_item` (`tipo`, `id_referencia`, `convenio_chave`),
    CONSTRAINT `fk_preco_convenio` FOREIGN KEY (`id_convenio`) REFERENCES `convenios` (`id_convenio`) ON DELETE RESTRICT,
    CONSTRAINT `fk_preco_usuario` FOREIGN KEY (`atualizado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_preco_valor` CHECK (`valor` >= 0),
    CONSTRAINT `chk_preco_copart` CHECK (`coparticipacao_pct` BETWEEN 0 AND 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `materiais` (
    `id_material` INT AUTO_INCREMENT PRIMARY KEY,
    `nome` VARCHAR(120) NOT NULL,
    `categoria` VARCHAR(40) NOT NULL DEFAULT 'Consumo',
    `unidade` VARCHAR(20) NOT NULL DEFAULT 'un',
    `custo_unitario` DECIMAL(10,2) NOT NULL,
    `ativo` TINYINT NOT NULL DEFAULT 1,
    UNIQUE KEY `uk_material_nome` (`nome`),
    CONSTRAINT `chk_material_custo` CHECK (`custo_unitario` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `consumo_materiais` (
    `id_consumo` INT AUTO_INCREMENT PRIMARY KEY,
    `id_material` INT NOT NULL,
    `quantidade` DECIMAL(10,2) NOT NULL,
    `custo_unitario` DECIMAL(10,2) NOT NULL COMMENT 'Custo no momento do uso',
    `id_profissional` INT DEFAULT NULL COMMENT 'Quem usou o material',
    `id_consulta` INT DEFAULT NULL,
    `setor` VARCHAR(60) NOT NULL DEFAULT 'Ambulatório',
    `registrado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_consumo_data` (`registrado_em`),
    CONSTRAINT `fk_consumo_material` FOREIGN KEY (`id_material`) REFERENCES `materiais` (`id_material`) ON DELETE RESTRICT,
    CONSTRAINT `fk_consumo_profissional` FOREIGN KEY (`id_profissional`) REFERENCES `profissionais` (`id_profissional`) ON DELETE RESTRICT,
    CONSTRAINT `fk_consumo_consulta` FOREIGN KEY (`id_consulta`) REFERENCES `consultas` (`id_consulta`) ON DELETE RESTRICT,
    CONSTRAINT `chk_consumo_qtd` CHECK (`quantidade` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE `profissionais`
    ADD COLUMN IF NOT EXISTS `vinculo` ENUM('clt', 'pj') NOT NULL DEFAULT 'clt',
    ADD COLUMN IF NOT EXISTS `salario_base` DECIMAL(10,2) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS `repasse_pct` DECIMAL(5,2) NOT NULL DEFAULT 0 COMMENT 'Medico PJ: % do faturado nas suas consultas';

-- Contas a receber e a pagar. origem+id_origem+parte impede faturar o mesmo atendimento duas vezes.
CREATE TABLE IF NOT EXISTS `lancamentos` (
    `id_lancamento` INT AUTO_INCREMENT PRIMARY KEY,
    `tipo` ENUM('receber', 'pagar') NOT NULL,
    `categoria` ENUM('consulta', 'exame', 'vacina', 'convenio', 'folha', 'material', 'fornecedor', 'imposto', 'aluguel', 'servico', 'outro') NOT NULL,
    `descricao` VARCHAR(200) NOT NULL,
    `valor` DECIMAL(12,2) NOT NULL,
    `vencimento` DATE NOT NULL,
    `status` ENUM('aberto', 'pago', 'cancelado') NOT NULL DEFAULT 'aberto',
    `pago_em` DATE DEFAULT NULL,
    `valor_pago` DECIMAL(12,2) DEFAULT NULL,
    `forma_pagamento` ENUM('pix', 'cartao', 'dinheiro', 'boleto', 'transferencia') DEFAULT NULL,
    `id_convenio` INT DEFAULT NULL,
    `id_paciente` INT DEFAULT NULL,
    `origem` VARCHAR(20) NOT NULL DEFAULT 'manual',
    `id_origem` INT DEFAULT NULL,
    `parte` ENUM('paciente', 'convenio', 'unico') DEFAULT NULL,
    `competencia` CHAR(7) NOT NULL COMMENT 'AAAA-MM',
    `motivo_cancelamento` VARCHAR(255) DEFAULT NULL,
    `criado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `criado_por` INT DEFAULT NULL,
    UNIQUE KEY `uk_lancamento_origem` (`origem`, `id_origem`, `parte`),
    INDEX `idx_lancamento_venc` (`tipo`, `status`, `vencimento`),
    INDEX `idx_lancamento_comp` (`competencia`, `tipo`),
    CONSTRAINT `fk_lancamento_convenio` FOREIGN KEY (`id_convenio`) REFERENCES `convenios` (`id_convenio`) ON DELETE RESTRICT,
    CONSTRAINT `fk_lancamento_paciente` FOREIGN KEY (`id_paciente`) REFERENCES `pacientes` (`id_paciente`) ON DELETE RESTRICT,
    CONSTRAINT `fk_lancamento_usuario` FOREIGN KEY (`criado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_lancamento_valor` CHECK (`valor` > 0),
    CONSTRAINT `chk_lancamento_pago` CHECK (`status` <> 'pago' OR (`pago_em` IS NOT NULL AND `valor_pago` IS NOT NULL)),
    CONSTRAINT `chk_lancamento_cancelado` CHECK (`status` <> 'cancelado' OR `motivo_cancelamento` IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `folha_pagamento` (
    `id_folha` INT AUTO_INCREMENT PRIMARY KEY,
    `id_profissional` INT NOT NULL,
    `competencia` CHAR(7) NOT NULL,
    `vinculo` ENUM('clt', 'pj') NOT NULL,
    `salario_base` DECIMAL(10,2) NOT NULL DEFAULT 0,
    `repasse` DECIMAL(10,2) NOT NULL DEFAULT 0,
    `adicionais` DECIMAL(10,2) NOT NULL DEFAULT 0,
    `descontos` DECIMAL(10,2) NOT NULL DEFAULT 0,
    `liquido` DECIMAL(10,2) AS (`salario_base` + `repasse` + `adicionais` - `descontos`) STORED,
    `status` ENUM('aberta', 'paga') NOT NULL DEFAULT 'aberta',
    `pago_em` DATE DEFAULT NULL,
    UNIQUE KEY `uk_folha_competencia` (`id_profissional`, `competencia`),
    CONSTRAINT `fk_folha_profissional` FOREIGN KEY (`id_profissional`) REFERENCES `profissionais` (`id_profissional`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `permissoes` (`codigo`, `descricao`)
SELECT v.`codigo`, v.`descricao` FROM (
    SELECT 'financeiro.lancamentos' AS `codigo`, 'Lancar, baixar e cancelar contas a receber e a pagar' AS `descricao`
    UNION ALL SELECT 'financeiro.precos', 'Manter tabela de precos e convenios'
    UNION ALL SELECT 'financeiro.folha', 'Gerar e pagar a folha (CLT e repasse medico)'
    UNION ALL SELECT 'financeiro.materiais', 'Manter custo de materiais e ver consumo'
) v WHERE NOT EXISTS (SELECT 1 FROM `permissoes` p WHERE p.`codigo` = v.`codigo`);

INSERT IGNORE INTO `grupos_permissoes` (`id_grupo`, `id_permissao`)
SELECT g.`id_grupo`, p.`id_permissao` FROM `grupos` g JOIN `permissoes` p
WHERE g.`nome` = 'financeiro'
  AND p.`codigo` IN ('financeiro.view', 'financeiro.lancamentos', 'financeiro.precos', 'financeiro.folha', 'financeiro.materiais');

-- Demonstracao ------------------------------------------------------------------------------
INSERT IGNORE INTO `convenios` (`id_convenio`, `nome`, `registro_ans`, `cnpj`, `prazo_pagamento_dias`) VALUES
(1, 'Vida Plena Saúde', '419999', '11222333000181', 30),
(2, 'Amparo Seguro Saúde', '429998', '22333444000172', 45),
(3, 'CoopMed Regional', '439997', '33444555000163', 30),
(4, 'Horizonte Saúde', '449996', '44555666000154', 60);

-- A ficha ja tinha o convenio em texto livre: liga ao cadastro (nomes ficticios na demonstracao)
UPDATE `pacientes` p
JOIN (SELECT 'Unimed' AS `texto`, 1 AS `id` UNION ALL SELECT 'Bradesco Saúde', 2 UNION ALL SELECT 'SulAmérica', 3 UNION ALL SELECT 'Amil', 4) m
  ON p.`convenio` = m.`texto`
JOIN `convenios` c ON c.`id_convenio` = m.`id`
SET p.`id_convenio` = c.`id_convenio`, p.`convenio` = c.`nome`
WHERE p.`id_convenio` IS NULL;

UPDATE `pacientes` p JOIN `convenios` c ON c.`nome` = p.`convenio`
SET p.`id_convenio` = c.`id_convenio`
WHERE p.`id_convenio` IS NULL;

INSERT IGNORE INTO `precos` (`tipo`, `id_referencia`, `id_convenio`, `valor`)
SELECT 'consulta', e.`id_especialidade`, NULL,
       CASE e.`nome` WHEN 'Emergência' THEN 480 WHEN 'Cardiologia' THEN 420 WHEN 'Psiquiatria' THEN 450
                     WHEN 'Clínica Geral' THEN 280 ELSE 330 + MOD(e.`id_especialidade`, 4) * 20 END
FROM `especialidades` e;

INSERT IGNORE INTO `precos` (`tipo`, `id_referencia`, `id_convenio`, `valor`)
SELECT 'exame', t.`id_tipo_exame`, NULL,
       CASE t.`categoria` WHEN 'Analises clinicas' THEN 35 + MOD(t.`id_tipo_exame`, 6) * 10
                          WHEN 'Imagem' THEN 160 + MOD(t.`id_tipo_exame`, 5) * 60
                          WHEN 'Cardiologia' THEN 140 + MOD(t.`id_tipo_exame`, 3) * 80
                          WHEN 'Genetica' THEN 1800 + MOD(t.`id_tipo_exame`, 4) * 600
                          ELSE 150 + MOD(t.`id_tipo_exame`, 4) * 40 END
FROM `tipos_exame` t;

INSERT IGNORE INTO `precos` (`tipo`, `id_referencia`, `id_convenio`, `valor`)
SELECT 'vacina', v.`id_vacina`, NULL, 90 + MOD(v.`id_vacina`, 4) * 45 FROM `vacinas` v;

-- Convenio paga uma fracao do particular; CoopMed nao cobre exames geneticos
INSERT IGNORE INTO `precos` (`tipo`, `id_referencia`, `id_convenio`, `valor`, `coparticipacao_pct`)
SELECT p.`tipo`, p.`id_referencia`, c.`id_convenio`,
       ROUND(p.`valor` * ELT(c.`id_convenio`, 0.70, 0.65, 0.80, 0.75), 2), ELT(c.`id_convenio`, 0, 20, 30, 10)
FROM `precos` p JOIN `convenios` c ON c.`id_convenio` IN (1, 2, 3, 4)
WHERE p.`id_convenio` IS NULL
  AND NOT (c.`id_convenio` = 3 AND p.`tipo` = 'exame'
           AND EXISTS (SELECT 1 FROM `tipos_exame` t WHERE t.`id_tipo_exame` = p.`id_referencia` AND t.`categoria` = 'Genetica'));

INSERT IGNORE INTO `materiais` (`nome`, `categoria`, `unidade`, `custo_unitario`) VALUES
('Luva de procedimento (par)', 'Consumo', 'par', 0.85),
('Seringa descartável 5 ml', 'Consumo', 'un', 0.62),
('Agulha 25x7', 'Consumo', 'un', 0.18),
('Gaze estéril (pacote)', 'Curativo', 'pct', 1.90),
('Esparadrapo 10 cm x 4,5 m', 'Curativo', 'rolo', 6.40),
('Atadura de crepe 10 cm', 'Curativo', 'un', 2.30),
('Soro fisiológico 0,9% 500 ml', 'Medicamento', 'frasco', 5.80),
('Dipirona 500 mg/ml ampola', 'Medicamento', 'ampola', 1.45),
('Álcool 70% 1 L', 'Consumo', 'frasco', 12.90),
('Máscara cirúrgica', 'EPI', 'un', 0.35),
('Máscara N95', 'EPI', 'un', 4.90),
('Eletrodo descartável para ECG', 'Exame', 'un', 0.70),
('Abaixador de língua', 'Consumo', 'un', 0.09),
('Cateter intravenoso 20G', 'Consumo', 'un', 3.20),
('Fio de sutura nylon 4-0', 'Cirúrgico', 'un', 9.80);

INSERT INTO `consumo_materiais` (`id_material`, `quantidade`, `custo_unitario`, `id_profissional`, `id_consulta`, `setor`, `registrado_em`)
SELECT m.`id_material`, 1 + MOD(c.`id_consulta` + m.`id_material`, 3), m.`custo_unitario`, c.`id_medico`, c.`id_consulta`,
       IF(c.`tipo` = 'emergencia', 'Pronto atendimento', 'Ambulatório'), DATE_ADD(c.`data_hora`, INTERVAL 20 MINUTE)
FROM `consultas` c JOIN `materiais` m ON m.`nome` IN ('Luva de procedimento (par)', 'Abaixador de língua', 'Máscara cirúrgica',
    'Gaze estéril (pacote)', 'Seringa descartável 5 ml', 'Dipirona 500 mg/ml ampola', 'Eletrodo descartável para ECG', 'Soro fisiológico 0,9% 500 ml')
WHERE c.`status` = 'realizada' AND MOD(c.`id_consulta` + m.`id_material`, 3) = 0
  AND NOT EXISTS (SELECT 1 FROM `consumo_materiais`);

-- Remuneracao: medicos PJ com repasse de 60%, parte dos medicos CLT; enfermagem e apoio CLT
UPDATE `profissionais` SET
    `vinculo` = IF(`tipo` = 'medico', 'pj', 'clt'),
    `salario_base` = CASE `tipo` WHEN 'medico' THEN 0 WHEN 'enfermeiro' THEN 3600 ELSE 2300 END,
    `repasse_pct` = IF(`tipo` = 'medico', 50, 0)
WHERE `salario_base` = 0 AND `repasse_pct` = 0;

-- Faturamento dos atendimentos ja realizados (mesmas regras do Finance.bill em Java)
INSERT IGNORE INTO `lancamentos` (`tipo`, `categoria`, `descricao`, `valor`, `vencimento`, `id_paciente`, `origem`, `id_origem`, `parte`, `competencia`)
SELECT 'receber', 'consulta', CONCAT('Consulta · ', e.`nome`, IF(pc.`id_preco` IS NULL, ' (particular)', ' (coparticipação)')),
       ROUND(IF(pc.`id_preco` IS NULL, pp.`valor`, pc.`valor` * pc.`coparticipacao_pct` / 100), 2), DATE(c.`data_hora`),
       c.`id_paciente`, 'consulta', c.`id_consulta`, 'paciente', DATE_FORMAT(c.`data_hora`, '%Y-%m')
FROM `consultas` c JOIN `especialidades` e ON e.`id_especialidade` = c.`id_especialidade` JOIN `pacientes` pa ON pa.`id_paciente` = c.`id_paciente`
LEFT JOIN `precos` pp ON pp.`tipo` = 'consulta' AND pp.`id_referencia` = c.`id_especialidade` AND pp.`id_convenio` IS NULL
LEFT JOIN `precos` pc ON pc.`tipo` = 'consulta' AND pc.`id_referencia` = c.`id_especialidade` AND pc.`id_convenio` = pa.`id_convenio`
WHERE c.`status` = 'realizada' AND ROUND(IF(pc.`id_preco` IS NULL, pp.`valor`, pc.`valor` * pc.`coparticipacao_pct` / 100), 2) > 0;

INSERT IGNORE INTO `lancamentos` (`tipo`, `categoria`, `descricao`, `valor`, `vencimento`, `id_convenio`, `id_paciente`, `origem`, `id_origem`, `parte`, `competencia`)
SELECT 'receber', 'convenio', CONCAT('Consulta · ', e.`nome`, ' · ', cv.`nome`), ROUND(pc.`valor` * (1 - pc.`coparticipacao_pct` / 100), 2),
       DATE_ADD(DATE(c.`data_hora`), INTERVAL cv.`prazo_pagamento_dias` DAY), cv.`id_convenio`, c.`id_paciente`, 'consulta', c.`id_consulta`, 'convenio',
       DATE_FORMAT(c.`data_hora`, '%Y-%m')
FROM `consultas` c JOIN `especialidades` e ON e.`id_especialidade` = c.`id_especialidade` JOIN `pacientes` pa ON pa.`id_paciente` = c.`id_paciente`
JOIN `precos` pc ON pc.`tipo` = 'consulta' AND pc.`id_referencia` = c.`id_especialidade` AND pc.`id_convenio` = pa.`id_convenio`
JOIN `convenios` cv ON cv.`id_convenio` = pa.`id_convenio`
WHERE c.`status` = 'realizada' AND pc.`coparticipacao_pct` < 100;

INSERT IGNORE INTO `lancamentos` (`tipo`, `categoria`, `descricao`, `valor`, `vencimento`, `id_paciente`, `origem`, `id_origem`, `parte`, `competencia`)
SELECT 'receber', 'exame', CONCAT('Exame · ', t.`nome`, IF(pc.`id_preco` IS NULL, ' (particular)', ' (coparticipação)')),
       ROUND(IF(pc.`id_preco` IS NULL, pp.`valor`, pc.`valor` * pc.`coparticipacao_pct` / 100), 2), DATE(x.`data_hora`),
       x.`id_paciente`, 'exame', x.`id_exame_agendado`, 'paciente', DATE_FORMAT(x.`data_hora`, '%Y-%m')
FROM `exames_agendados` x JOIN `tipos_exame` t ON t.`id_tipo_exame` = x.`id_tipo_exame` JOIN `pacientes` pa ON pa.`id_paciente` = x.`id_paciente`
LEFT JOIN `precos` pp ON pp.`tipo` = 'exame' AND pp.`id_referencia` = x.`id_tipo_exame` AND pp.`id_convenio` IS NULL
LEFT JOIN `precos` pc ON pc.`tipo` = 'exame' AND pc.`id_referencia` = x.`id_tipo_exame` AND pc.`id_convenio` = pa.`id_convenio`
WHERE x.`status` = 'realizado' AND ROUND(IF(pc.`id_preco` IS NULL, pp.`valor`, pc.`valor` * pc.`coparticipacao_pct` / 100), 2) > 0;

INSERT IGNORE INTO `lancamentos` (`tipo`, `categoria`, `descricao`, `valor`, `vencimento`, `id_convenio`, `id_paciente`, `origem`, `id_origem`, `parte`, `competencia`)
SELECT 'receber', 'convenio', CONCAT('Exame · ', t.`nome`, ' · ', cv.`nome`), ROUND(pc.`valor` * (1 - pc.`coparticipacao_pct` / 100), 2),
       DATE_ADD(DATE(x.`data_hora`), INTERVAL cv.`prazo_pagamento_dias` DAY), cv.`id_convenio`, x.`id_paciente`, 'exame', x.`id_exame_agendado`, 'convenio',
       DATE_FORMAT(x.`data_hora`, '%Y-%m')
FROM `exames_agendados` x JOIN `tipos_exame` t ON t.`id_tipo_exame` = x.`id_tipo_exame` JOIN `pacientes` pa ON pa.`id_paciente` = x.`id_paciente`
JOIN `precos` pc ON pc.`tipo` = 'exame' AND pc.`id_referencia` = x.`id_tipo_exame` AND pc.`id_convenio` = pa.`id_convenio`
JOIN `convenios` cv ON cv.`id_convenio` = pa.`id_convenio`
WHERE x.`status` = 'realizado' AND pc.`coparticipacao_pct` < 100;

INSERT IGNORE INTO `lancamentos` (`tipo`, `categoria`, `descricao`, `valor`, `vencimento`, `id_paciente`, `origem`, `id_origem`, `parte`, `competencia`)
SELECT 'receber', 'vacina', CONCAT('Vacina · ', v.`nome`), pp.`valor`, DATE(a.`aplicada_em`), a.`id_paciente`, 'vacina', a.`id_aplicacao`, 'paciente',
       DATE_FORMAT(a.`aplicada_em`, '%Y-%m')
FROM `vacinas_aplicadas` a JOIN `vacinas` v ON v.`id_vacina` = a.`id_vacina`
JOIN `precos` pp ON pp.`tipo` = 'vacina' AND pp.`id_referencia` = a.`id_vacina` AND pp.`id_convenio` IS NULL;

-- Recebimentos ja vencidos: a maioria foi paga; cerca de 1 em 7 ficou em atraso (inadimplencia)
UPDATE `lancamentos` SET `status` = 'pago', `pago_em` = `vencimento`, `valor_pago` = `valor`,
    `forma_pagamento` = IF(`parte` = 'convenio', 'transferencia', ELT(1 + MOD(`id_lancamento`, 3), 'pix', 'cartao', 'dinheiro'))
WHERE `tipo` = 'receber' AND `status` = 'aberto' AND `vencimento` < CURDATE() AND MOD(`id_lancamento`, 7) <> 0;

-- Despesas fixas do mes atual e do anterior (os meses com atendimentos na demonstracao).
-- Porte de clinica pequena; o imposto e 5% do faturado na competencia.
INSERT IGNORE INTO `lancamentos` (`tipo`, `categoria`, `descricao`, `valor`, `vencimento`, `origem`, `id_origem`, `parte`, `competencia`)
SELECT 'pagar', d.`categoria`, d.`descricao`,
       IF(d.`k` = 4, GREATEST(50, ROUND(0.05 * (SELECT COALESCE(SUM(l.`valor`), 0) FROM `lancamentos` l WHERE l.`tipo` = 'receber'
              AND l.`competencia` = DATE_FORMAT(CURDATE() - INTERVAL m.`m` MONTH, '%Y-%m')), 2)), d.`valor` + m.`m` * d.`variacao`),
       DATE_ADD(DATE_FORMAT(CURDATE() - INTERVAL m.`m` MONTH, '%Y-%m-01'), INTERVAL d.`dia` - 1 DAY),
       'demo', m.`m` * 100 + d.`k`, 'unico', DATE_FORMAT(CURDATE() - INTERVAL m.`m` MONTH, '%Y-%m')
FROM (SELECT 0 AS `m` UNION ALL SELECT 1) m
JOIN (SELECT 1 AS `k`, 'aluguel' AS `categoria`, 'Aluguel das salas' AS `descricao`, 3900.00 AS `valor`, 0.00 AS `variacao`, 10 AS `dia`
      UNION ALL SELECT 2, 'servico', 'Energia elétrica', 820.00, -45.00, 15
      UNION ALL SELECT 3, 'servico', 'Internet e telefonia', 260.00, 0.00, 12
      UNION ALL SELECT 4, 'imposto', 'ISS sobre o faturamento (5%)', 0.00, 0.00, 20
      UNION ALL SELECT 5, 'fornecedor', 'Distribuidora de materiais hospitalares', 1200.00, -85.00, 25
      UNION ALL SELECT 6, 'servico', 'Limpeza e higienização terceirizada', 1500.00, 0.00, 5
      UNION ALL SELECT 7, 'servico', 'Licenças de software e nuvem', 390.00, 0.00, 8) d;

UPDATE `lancamentos` SET `status` = 'pago', `pago_em` = `vencimento`, `valor_pago` = `valor`, `forma_pagamento` = 'boleto'
WHERE `tipo` = 'pagar' AND `origem` = 'demo' AND `status` = 'aberto' AND `vencimento` < CURDATE() - INTERVAL 1 DAY
  AND NOT (`id_origem` = 2 AND `vencimento` >= CURDATE() - INTERVAL 40 DAY);

-- Folha do mes anterior (mesmas regras do Finance.generatePayroll); a do mes atual e gerada pela tela
INSERT IGNORE INTO `folha_pagamento` (`id_profissional`, `competencia`, `vinculo`, `salario_base`, `repasse`, `descontos`)
SELECT p.`id_profissional`, cmp.`c`, p.`vinculo`, p.`salario_base`,
       ROUND(p.`repasse_pct` / 100 * COALESCE((SELECT SUM(l.`valor`) FROM `lancamentos` l JOIN `consultas` c ON c.`id_consulta` = l.`id_origem`
            WHERE l.`origem` = 'consulta' AND l.`tipo` = 'receber' AND l.`status` <> 'cancelado' AND c.`id_medico` = p.`id_profissional`
              AND l.`competencia` = cmp.`c`), 0), 2),
       IF(p.`vinculo` = 'clt', ROUND(p.`salario_base` * 0.11, 2), 0)
FROM `profissionais` p
JOIN (SELECT DATE_FORMAT(CURDATE() - INTERVAL 1 MONTH, '%Y-%m') AS `c`) cmp
WHERE p.`ativo` = 1 AND (p.`salario_base` > 0 OR p.`repasse_pct` > 0);

DELETE FROM `folha_pagamento` WHERE `salario_base` = 0 AND `repasse` = 0 AND `adicionais` = 0 AND `status` = 'aberta';

INSERT IGNORE INTO `lancamentos` (`tipo`, `categoria`, `descricao`, `valor`, `vencimento`, `origem`, `id_origem`, `parte`, `competencia`)
SELECT 'pagar', 'folha', CONCAT(IF(f.`vinculo` = 'pj', 'Repasse médico · ', 'Salário · '), pr.`nome`, ' · ', f.`competencia`), f.`liquido`,
       DATE_ADD(STR_TO_DATE(CONCAT(f.`competencia`, '-05'), '%Y-%m-%d'), INTERVAL 1 MONTH), 'folha', f.`id_folha`, 'unico', f.`competencia`
FROM `folha_pagamento` f JOIN `profissionais` pr ON pr.`id_profissional` = f.`id_profissional`
WHERE f.`liquido` > 0;

UPDATE `folha_pagamento` SET `status` = 'paga', `pago_em` = DATE_ADD(STR_TO_DATE(CONCAT(`competencia`, '-05'), '%Y-%m-%d'), INTERVAL 1 MONTH)
WHERE `status` = 'aberta' AND DATE_ADD(STR_TO_DATE(CONCAT(`competencia`, '-05'), '%Y-%m-%d'), INTERVAL 1 MONTH) < CURDATE();

UPDATE `lancamentos` l JOIN `folha_pagamento` f ON l.`origem` = 'folha' AND l.`id_origem` = f.`id_folha`
SET l.`status` = 'pago', l.`pago_em` = f.`pago_em`, l.`valor_pago` = l.`valor`, l.`forma_pagamento` = 'transferencia'
WHERE f.`status` = 'paga' AND l.`status` = 'aberto';
