-- Estoque de materiais e previsao de reposicao.
-- O saldo (estoque_atual) so muda por movimento: entrada (compra), saida (consumo) ou ajuste (inventario).
-- A previsao usa o consumo dos ultimos 90 dias, o prazo de reposicao e a cobertura desejada de cada item.

ALTER TABLE `materiais`
    ADD COLUMN IF NOT EXISTS `estoque_atual` DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Saldo atual, alterado somente por movimento',
    ADD COLUMN IF NOT EXISTS `estoque_minimo` DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Piso manual do estoque de seguranca',
    ADD COLUMN IF NOT EXISTS `prazo_reposicao_dias` SMALLINT NOT NULL DEFAULT 7 COMMENT 'Dias entre o pedido e a chegada do material',
    ADD COLUMN IF NOT EXISTS `cobertura_alvo_dias` SMALLINT NOT NULL DEFAULT 30 COMMENT 'Dias de consumo que cada compra deve cobrir';

ALTER TABLE `materiais`
    ADD CONSTRAINT `chk_material_estoque` CHECK (`estoque_atual` >= 0 AND `estoque_minimo` >= 0),
    ADD CONSTRAINT `chk_material_prazos` CHECK (`prazo_reposicao_dias` BETWEEN 1 AND 180 AND `cobertura_alvo_dias` BETWEEN 7 AND 365);

CREATE TABLE IF NOT EXISTS `estoque_movimentos` (
    `id_movimento` INT AUTO_INCREMENT PRIMARY KEY,
    `id_material` INT NOT NULL,
    `tipo` ENUM('entrada', 'saida', 'ajuste') NOT NULL,
    `quantidade` DECIMAL(12,2) NOT NULL COMMENT 'Positivo entra, negativo sai',
    `saldo_apos` DECIMAL(12,2) NOT NULL,
    `custo_unitario` DECIMAL(10,2) NOT NULL,
    `id_consumo` INT DEFAULT NULL,
    `id_lancamento` INT DEFAULT NULL COMMENT 'Conta a pagar gerada pela compra',
    `fornecedor` VARCHAR(120) DEFAULT NULL,
    `documento` VARCHAR(60) DEFAULT NULL COMMENT 'Nota fiscal ou pedido',
    `motivo` VARCHAR(255) DEFAULT NULL,
    `registrado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `registrado_por` INT DEFAULT NULL,
    INDEX `idx_movimento_material` (`id_material`, `registrado_em`),
    INDEX `idx_movimento_data` (`registrado_em`),
    CONSTRAINT `fk_movimento_material` FOREIGN KEY (`id_material`) REFERENCES `materiais` (`id_material`) ON DELETE RESTRICT,
    CONSTRAINT `fk_movimento_consumo` FOREIGN KEY (`id_consumo`) REFERENCES `consumo_materiais` (`id_consumo`) ON DELETE RESTRICT,
    CONSTRAINT `fk_movimento_lancamento` FOREIGN KEY (`id_lancamento`) REFERENCES `lancamentos` (`id_lancamento`) ON DELETE RESTRICT,
    CONSTRAINT `fk_movimento_usuario` FOREIGN KEY (`registrado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_movimento_qtd` CHECK (`quantidade` <> 0),
    CONSTRAINT `chk_movimento_saldo` CHECK (`saldo_apos` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Demonstracao -------------------------------------------------------------------------------
-- Uso geral dos setores nos ultimos 120 dias, para a previsao ter historico: ritmo proprio de cada
-- item, menos uso no sabado e no domingo, variacao diaria e tendencia (alguns itens sobem, outros caem).
-- O custo no momento do uso era um pouco menor no passado (reajuste de fornecedor).
INSERT INTO `consumo_materiais` (`id_material`, `quantidade`, `custo_unitario`, `id_profissional`, `setor`, `registrado_em`)
SELECT x.`id_material`, x.`qtd`, x.`custo`, NULL, x.`setor`, x.`quando`
FROM (
    SELECT m.`id_material`,
           ROUND(r.`ritmo`
                 * CASE DAYOFWEEK(CURDATE() - INTERVAL d.`n` DAY) WHEN 1 THEN 0.35 WHEN 7 THEN 0.6 WHEN 2 THEN 1.15 ELSE 1 END
                 * (1 + r.`tendencia` * (60 - d.`n`) / 120)
                 * (0.7 + MOD(d.`n` * 37 + m.`id_material` * 11, 7) * 0.1)) AS `qtd`,
           ROUND(m.`custo_unitario` * (1 - 0.0004 * d.`n`), 2) AS `custo`,
           IF(DAYOFWEEK(CURDATE() - INTERVAL d.`n` DAY) IN (1, 7) OR MOD(d.`n` + m.`id_material`, 4) = 0, 'Pronto atendimento', 'Ambulatório') AS `setor`,
           TIMESTAMP(CURDATE() - INTERVAL d.`n` DAY, MAKETIME(7 + MOD(d.`n` * 7 + m.`id_material`, 11), MOD(d.`n` * 13 + m.`id_material`, 60), 0)) AS `quando`
    FROM (SELECT t.`k` * 10 + u.`k` + 1 AS `n`
          FROM (SELECT 0 AS `k` UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5
                UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9 UNION ALL SELECT 10 UNION ALL SELECT 11) t
          CROSS JOIN (SELECT 0 AS `k` UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5
                UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) u) d
    JOIN `materiais` m
    JOIN (SELECT 'Luva de procedimento (par)' AS `nome`, 16 AS `ritmo`, 0.20 AS `tendencia`
          UNION ALL SELECT 'Seringa descartável 5 ml', 8, 0.10
          UNION ALL SELECT 'Agulha 25x7', 9, 0.10
          UNION ALL SELECT 'Gaze estéril (pacote)', 5, 0.15
          UNION ALL SELECT 'Esparadrapo 10 cm x 4,5 m', 0.6, 0
          UNION ALL SELECT 'Atadura de crepe 10 cm', 1.3, 0.05
          UNION ALL SELECT 'Soro fisiológico 0,9% 500 ml', 3, 0.25
          UNION ALL SELECT 'Dipirona 500 mg/ml ampola', 4, 0.10
          UNION ALL SELECT 'Álcool 70% 1 L', 0.5, 0
          UNION ALL SELECT 'Máscara cirúrgica', 14, -0.10
          UNION ALL SELECT 'Máscara N95', 1.6, -0.30
          UNION ALL SELECT 'Eletrodo descartável para ECG', 6, 0.05
          UNION ALL SELECT 'Abaixador de língua', 7, 0
          UNION ALL SELECT 'Cateter intravenoso 20G', 1.5, 0.20
          UNION ALL SELECT 'Fio de sutura nylon 4-0', 0.8, 0) r ON r.`nome` = m.`nome`
) x
WHERE x.`qtd` >= 1
  AND NOT EXISTS (SELECT 1 FROM `consumo_materiais` c WHERE c.`id_profissional` IS NULL AND c.`id_consulta` IS NULL);

-- Prazo de reposicao de cada fornecedor e um item que exige piso minimo (soro).
UPDATE `materiais` SET `prazo_reposicao_dias` = ELT(1 + MOD(`id_material`, 4), 5, 7, 10, 15)
WHERE `prazo_reposicao_dias` = 7;
UPDATE `materiais` SET `estoque_minimo` = 40 WHERE `nome` = 'Soro fisiológico 0,9% 500 ml';

-- Saldo de implantacao: de poucos dias a mais de dois meses de consumo, para a demonstracao mostrar
-- item em ruptura, critico, a repor, em atencao e confortavel.
UPDATE `materiais` m
JOIN (SELECT `id_material`, SUM(`quantidade`) / 30 AS `dia` FROM `consumo_materiais`
      WHERE `registrado_em` >= CURDATE() - INTERVAL 30 DAY GROUP BY `id_material`) c ON c.`id_material` = m.`id_material`
SET m.`estoque_atual` = IF(m.`nome` = 'Máscara N95', 0, CEIL(c.`dia` * ELT(1 + MOD(m.`id_material` * 7, 6), 4, 11, 18, 30, 48, 75)))
WHERE m.`estoque_atual` = 0;

INSERT INTO `estoque_movimentos` (`id_material`, `tipo`, `quantidade`, `saldo_apos`, `custo_unitario`, `motivo`, `registrado_em`)
SELECT m.`id_material`, 'ajuste', m.`estoque_atual`, m.`estoque_atual`, m.`custo_unitario`, 'Inventário de implantação do estoque', NOW()
FROM `materiais` m
WHERE m.`estoque_atual` > 0
  AND NOT EXISTS (SELECT 1 FROM `estoque_movimentos` e WHERE e.`id_material` = m.`id_material`);
