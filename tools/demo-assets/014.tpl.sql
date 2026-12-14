-- Resultados de exame: quem realizou o exame (medico ou enfermagem) registra o laudo e anexa
-- imagens/PDF. O resultado entra no prontuario (medico solicitante e equipe com vinculo) e no
-- portal do paciente, com historico de quem abriu cada anexo. Os anexos ficam no banco
-- (MEDIUMBLOB) para nao se perderem em hospedagens com disco efemero.

ALTER TABLE `exames_agendados`
    ADD COLUMN IF NOT EXISTS `id_executante` INT DEFAULT NULL COMMENT 'Profissional que realizou o exame',
    ADD COLUMN IF NOT EXISTS `realizado_em` DATETIME DEFAULT NULL;
ALTER TABLE `exames_agendados`
    ADD CONSTRAINT `fk_ea_executante` FOREIGN KEY (`id_executante`) REFERENCES `profissionais` (`id_profissional`) ON DELETE RESTRICT;

CREATE TABLE IF NOT EXISTS `resultados_exame` (
    `id_resultado` INT AUTO_INCREMENT PRIMARY KEY,
    `id_paciente` INT NOT NULL,
    `id_exame_agendado` INT DEFAULT NULL,
    `id_solicitacao` INT DEFAULT NULL COMMENT 'Pedido do medico (tabela exames)',
    `nome_exame` VARCHAR(200) NOT NULL,
    `id_executante` INT NOT NULL COMMENT 'Profissional que realizou e laudou',
    `realizado_em` DATETIME NOT NULL,
    `laudo` TEXT NOT NULL,
    `conclusao` VARCHAR(500) DEFAULT NULL,
    `critico` TINYINT NOT NULL DEFAULT 0 COMMENT 'Valor critico: avisa o medico solicitante na hora',
    `liberado_portal` TINYINT NOT NULL DEFAULT 1 COMMENT '0 = medico entrega pessoalmente antes de liberar',
    `liberado_em` DATETIME DEFAULT NULL,
    `liberado_por` INT DEFAULT NULL,
    `complementa_id` INT DEFAULT NULL COMMENT 'Laudo complementar de outro resultado',
    `registrado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `registrado_por` INT DEFAULT NULL,
    INDEX `idx_resultado_paciente` (`id_paciente`, `realizado_em`),
    INDEX `idx_resultado_executante` (`id_executante`, `registrado_em`),
    CONSTRAINT `fk_resultado_paciente` FOREIGN KEY (`id_paciente`) REFERENCES `pacientes` (`id_paciente`) ON DELETE RESTRICT,
    CONSTRAINT `fk_resultado_agendado` FOREIGN KEY (`id_exame_agendado`) REFERENCES `exames_agendados` (`id_exame_agendado`) ON DELETE RESTRICT,
    CONSTRAINT `fk_resultado_solicitacao` FOREIGN KEY (`id_solicitacao`) REFERENCES `exames` (`id_exame`) ON DELETE RESTRICT,
    CONSTRAINT `fk_resultado_executante` FOREIGN KEY (`id_executante`) REFERENCES `profissionais` (`id_profissional`) ON DELETE RESTRICT,
    CONSTRAINT `fk_resultado_complementa` FOREIGN KEY (`complementa_id`) REFERENCES `resultados_exame` (`id_resultado`) ON DELETE RESTRICT,
    CONSTRAINT `fk_resultado_liberado_por` FOREIGN KEY (`liberado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `fk_resultado_registrado_por` FOREIGN KEY (`registrado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_resultado_origem` CHECK (`id_exame_agendado` IS NOT NULL OR `id_solicitacao` IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `anexos_exame` (
    `id_anexo` INT AUTO_INCREMENT PRIMARY KEY,
    `id_resultado` INT NOT NULL,
    `nome_original` VARCHAR(200) NOT NULL,
    `mime_type` VARCHAR(60) NOT NULL,
    `tamanho_bytes` INT NOT NULL,
    `sha256` CHAR(64) NOT NULL COMMENT 'Integridade do arquivo',
    `conteudo` MEDIUMBLOB NOT NULL,
    `enviado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_anexo_resultado` (`id_resultado`),
    CONSTRAINT `fk_anexo_resultado` FOREIGN KEY (`id_resultado`) REFERENCES `resultados_exame` (`id_resultado`) ON DELETE RESTRICT,
    CONSTRAINT `chk_anexo_tipo` CHECK (`mime_type` IN ('image/jpeg', 'image/png', 'application/pdf')),
    CONSTRAINT `chk_anexo_tamanho` CHECK (`tamanho_bytes` BETWEEN 1 AND 10485760)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

DROP TRIGGER IF EXISTS `trg_resultado_exame_sem_exclusao`;
CREATE TRIGGER `trg_resultado_exame_sem_exclusao` BEFORE DELETE ON `resultados_exame`
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Resultado de exame nao pode ser excluido; registre um laudo complementar.';

DROP TRIGGER IF EXISTS `trg_anexo_exame_imutavel`;
CREATE TRIGGER `trg_anexo_exame_imutavel` BEFORE UPDATE ON `anexos_exame`
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Anexo de exame nao pode ser alterado.';

INSERT INTO `permissoes` (`codigo`, `descricao`)
SELECT v.`codigo`, v.`descricao` FROM (
    SELECT 'exames.resultado.registrar' AS `codigo`, 'Registrar laudo e anexar imagens/PDF de exame realizado' AS `descricao`
    UNION ALL SELECT 'exames.resultado.liberar', 'Liberar no portal um resultado retido para entrega pessoal'
) v WHERE NOT EXISTS (SELECT 1 FROM `permissoes` p WHERE p.`codigo` = v.`codigo`);

INSERT IGNORE INTO `grupos_permissoes` (`id_grupo`, `id_permissao`)
SELECT g.`id_grupo`, p.`id_permissao` FROM `grupos` g JOIN `permissoes` p
WHERE (g.`nome` = 'medico' AND p.`codigo` IN ('exames.resultado.registrar', 'exames.resultado.liberar'))
   OR (g.`nome` = 'enfermeiro' AND p.`codigo` = 'exames.resultado.registrar');

-- Demonstracao ------------------------------------------------------------------------------
-- Radiologista (senha igual a dos outros medicos de demonstracao: medico123)
INSERT INTO `especialidades` (`nome`)
SELECT 'Radiologia e Diagnóstico por Imagem' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `especialidades` WHERE `nome` = 'Radiologia e Diagnóstico por Imagem');

INSERT INTO `usuarios` (`nome`, `email`, `senha_hash`, `status`, `primeiro_acesso`)
SELECT 'Yara Lopes', 'yara.radiologia@hospital.local', u.`senha_hash`, 1, 0 FROM `usuarios` u
WHERE u.`email` = 'rui.neuro@hospital.local'
  AND NOT EXISTS (SELECT 1 FROM `usuarios` WHERE `email` = 'yara.radiologia@hospital.local');

INSERT IGNORE INTO `usuarios_grupos` (`id_usuario`, `id_grupo`)
SELECT u.`id_usuario`, g.`id_grupo` FROM `usuarios` u JOIN `grupos` g ON g.`nome` = 'medico'
WHERE u.`email` = 'yara.radiologia@hospital.local';

INSERT INTO `profissionais` (`id_usuario`, `tipo`, `nome`, `email`, `telefone`)
SELECT u.`id_usuario`, 'medico', 'Yara Lopes', u.`email`, '(11) 3000-4410' FROM `usuarios` u
WHERE u.`email` = 'yara.radiologia@hospital.local'
  AND NOT EXISTS (SELECT 1 FROM `profissionais` p WHERE p.`id_usuario` = u.`id_usuario`);

INSERT IGNORE INTO `medicos` (`id_profissional`, `crm`, `crm_uf`, `duracao_consulta_min`)
SELECT p.`id_profissional`, '184410', 'SP', 20 FROM `profissionais` p JOIN `usuarios` u ON u.`id_usuario` = p.`id_usuario`
WHERE u.`email` = 'yara.radiologia@hospital.local';

INSERT IGNORE INTO `medico_especialidades` (`id_profissional`, `id_especialidade`)
SELECT p.`id_profissional`, e.`id_especialidade` FROM `profissionais` p JOIN `usuarios` u ON u.`id_usuario` = p.`id_usuario`
JOIN `especialidades` e ON e.`nome` = 'Radiologia e Diagnóstico por Imagem'
WHERE u.`email` = 'yara.radiologia@hospital.local';

INSERT INTO `disponibilidades_medico` (`id_profissional`, `dia_semana`, `hora_inicio`, `hora_fim`)
SELECT p.`id_profissional`, d.`dia`, '13:00:00', '17:00:00'
FROM `profissionais` p JOIN `usuarios` u ON u.`id_usuario` = p.`id_usuario`
JOIN (SELECT 1 AS `dia` UNION ALL SELECT 3 UNION ALL SELECT 5) d
WHERE u.`email` = 'yara.radiologia@hospital.local'
  AND NOT EXISTS (SELECT 1 FROM `disponibilidades_medico` x WHERE x.`id_profissional` = p.`id_profissional`);

-- Ana (paciente 1): raio-X pedido pela Dra. Marina na consulta 9001, feito e laudado pela radiologista
INSERT INTO `exames_agendados` (`id_paciente`, `id_tipo_exame`, `id_local`, `id_solicitacao`, `data_hora`, `duracao_min`, `status`,
                                `origem`, `id_executante`, `realizado_em`)
SELECT 1, 4, 2, e.`id_exame`, TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 18 DAY), '10:15:00'), 15, 'realizado', 'recepcao',
       p.`id_profissional`, TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 18 DAY), '10:22:00')
FROM `exames` e, `profissionais` p JOIN `usuarios` u ON u.`id_usuario` = p.`id_usuario`
WHERE e.`id_consulta` = 9001 AND e.`id_tipo_exame` = 4 AND u.`email` = 'yara.radiologia@hospital.local'
  AND NOT EXISTS (SELECT 1 FROM `exames_agendados` x WHERE x.`id_solicitacao` = e.`id_exame`)
LIMIT 1;

INSERT INTO `resultados_exame` (`id_paciente`, `id_exame_agendado`, `id_solicitacao`, `nome_exame`, `id_executante`, `realizado_em`,
                                `laudo`, `conclusao`, `liberado_portal`, `liberado_em`, `registrado_em`, `registrado_por`)
SELECT 1, x.`id_exame_agendado`, x.`id_solicitacao`, 'Raio-X de tórax', x.`id_executante`, x.`realizado_em`,
       'Incidências PA e perfil. Campos pulmonares com transparência preservada, sem consolidações ou derrames. Área cardíaca dentro dos limites da normalidade. Seios costofrênicos livres. Arcabouço ósseo sem alterações.',
       'Raio-X de tórax sem alterações.', 1, DATE_ADD(x.`realizado_em`, INTERVAL 3 HOUR), DATE_ADD(x.`realizado_em`, INTERVAL 3 HOUR), p.`id_usuario`
FROM `exames_agendados` x JOIN `profissionais` p ON p.`id_profissional` = x.`id_executante`
WHERE x.`id_paciente` = 1 AND x.`id_tipo_exame` = 4 AND x.`id_executante` IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM `resultados_exame` r WHERE r.`id_exame_agendado` = x.`id_exame_agendado`)
LIMIT 1;

-- Imagem real de demonstracao: "Chest Xray PA 3-8-2010", Stillwaterising, Wikimedia Commons, CC0
INSERT INTO `anexos_exame` (`id_resultado`, `nome_original`, `mime_type`, `tamanho_bytes`, `sha256`, `conteudo`, `enviado_em`)
SELECT r.`id_resultado`, 'raio-x-torax-pa.jpg', 'image/jpeg', LENGTH(f.`b`), SHA2(f.`b`, 256), f.`b`, r.`registrado_em`
FROM `resultados_exame` r JOIN (SELECT FROM_BASE64('{{XRAY}}') AS `b`) f
WHERE r.`id_paciente` = 1 AND r.`nome_exame` = 'Raio-X de tórax'
  AND NOT EXISTS (SELECT 1 FROM `anexos_exame` a WHERE a.`id_resultado` = r.`id_resultado`)
LIMIT 1;

-- Hemograma coletado pela enfermagem, com laudo em PDF
INSERT INTO `exames_agendados` (`id_paciente`, `id_tipo_exame`, `id_local`, `data_hora`, `duracao_min`, `status`, `origem`, `id_executante`, `realizado_em`)
SELECT 1, 1, 1, TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 10 DAY), '07:40:00'), 10, 'realizado', 'portal', 2,
       TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 10 DAY), '07:44:00')
FROM DUAL WHERE EXISTS (SELECT 1 FROM `enfermeiros` WHERE `id_profissional` = 2)
  AND NOT EXISTS (SELECT 1 FROM `exames_agendados` WHERE `id_paciente` = 1 AND `id_tipo_exame` = 1);

INSERT INTO `resultados_exame` (`id_paciente`, `id_exame_agendado`, `nome_exame`, `id_executante`, `realizado_em`, `laudo`, `conclusao`,
                                `liberado_portal`, `liberado_em`, `registrado_em`)
SELECT 1, x.`id_exame_agendado`, 'Hemograma completo', 2, x.`realizado_em`,
       'Hemácias 4,6 milhões/mm³; hemoglobina 13,4 g/dL; hematócrito 40%; leucócitos 7.200/mm³; plaquetas 245.000/mm³.',
       'Hemograma dentro dos valores de referência.', 1, DATE_ADD(x.`realizado_em`, INTERVAL 1 DAY), DATE_ADD(x.`realizado_em`, INTERVAL 1 DAY)
FROM `exames_agendados` x WHERE x.`id_paciente` = 1 AND x.`id_tipo_exame` = 1 AND x.`id_executante` = 2
  AND NOT EXISTS (SELECT 1 FROM `resultados_exame` r WHERE r.`id_exame_agendado` = x.`id_exame_agendado`)
LIMIT 1;

INSERT INTO `anexos_exame` (`id_resultado`, `nome_original`, `mime_type`, `tamanho_bytes`, `sha256`, `conteudo`, `enviado_em`)
SELECT r.`id_resultado`, 'hemograma.pdf', 'application/pdf', LENGTH(f.`b`), SHA2(f.`b`, 256), f.`b`, r.`registrado_em`
FROM `resultados_exame` r JOIN (SELECT FROM_BASE64('{{PDF}}') AS `b`) f
WHERE r.`id_paciente` = 1 AND r.`nome_exame` = 'Hemograma completo'
  AND NOT EXISTS (SELECT 1 FROM `anexos_exame` a WHERE a.`id_resultado` = r.`id_resultado`)
LIMIT 1;

-- Pedidos da Dra. Marina na consulta 9001: sorologia e eletrocardiograma
INSERT INTO `exames` (`id_consulta`, `id_medico`, `id_tipo_exame`, `nome_exame`, `codigo`, `justificativa`, `solicitado_em`)
SELECT c.`id_consulta`, c.`id_medico`, t.`id_tipo_exame`, t.`nome`, t.`codigo`, 'Rotina de check-up', DATE_ADD(c.`data_hora`, INTERVAL 25 MINUTE)
FROM `consultas` c JOIN `tipos_exame` t ON t.`id_tipo_exame` IN (6, 140)
WHERE c.`id_consulta` = 9001
  AND NOT EXISTS (SELECT 1 FROM `exames` e WHERE e.`id_consulta` = 9001 AND e.`id_tipo_exame` = t.`id_tipo_exame`);

-- Sorologia retida: o medico entrega pessoalmente antes de liberar no portal
INSERT INTO `exames_agendados` (`id_paciente`, `id_tipo_exame`, `id_local`, `id_solicitacao`, `data_hora`, `duracao_min`, `status`, `origem`,
                                `id_executante`, `realizado_em`)
SELECT 1, 140, 1, (SELECT e.`id_exame` FROM `exames` e WHERE e.`id_consulta` = 9001 AND e.`id_tipo_exame` = 140 LIMIT 1),
       TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 6 DAY), '08:10:00'), 10, 'realizado', 'recepcao', 2,
       TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 6 DAY), '08:14:00')
FROM DUAL WHERE EXISTS (SELECT 1 FROM `tipos_exame` WHERE `id_tipo_exame` = 140)
  AND EXISTS (SELECT 1 FROM `enfermeiros` WHERE `id_profissional` = 2)
  AND NOT EXISTS (SELECT 1 FROM `exames_agendados` WHERE `id_paciente` = 1 AND `id_tipo_exame` = 140);

INSERT INTO `resultados_exame` (`id_paciente`, `id_exame_agendado`, `nome_exame`, `id_executante`, `realizado_em`, `laudo`, `conclusao`,
                                `liberado_portal`, `registrado_em`)
SELECT 1, x.`id_exame_agendado`, 'Sorologia HIV 1 e 2', 2, x.`realizado_em`,
       'Pesquisa de anticorpos anti-HIV 1 e 2 e antígeno p24 (quimioluminescência): não reagente.',
       'Não reagente.', 0, DATE_ADD(x.`realizado_em`, INTERVAL 1 DAY)
FROM `exames_agendados` x WHERE x.`id_paciente` = 1 AND x.`id_tipo_exame` = 140
  AND NOT EXISTS (SELECT 1 FROM `resultados_exame` r WHERE r.`id_exame_agendado` = x.`id_exame_agendado`)
LIMIT 1;

-- Eletrocardiograma agendado (ainda sem laudo): aparece na lista de trabalho de quem executa
INSERT INTO `exames_agendados` (`id_paciente`, `id_tipo_exame`, `id_local`, `id_solicitacao`, `data_hora`, `duracao_min`, `status`, `origem`)
SELECT 1, 6, 3, (SELECT e.`id_exame` FROM `exames` e WHERE e.`id_consulta` = 9001 AND e.`id_tipo_exame` = 6 LIMIT 1), TIMESTAMP(DATE_SUB(CURDATE(), INTERVAL 1 DAY), '09:00:00'), 20, 'agendado', 'recepcao'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `exames_agendados` WHERE `id_paciente` = 1 AND `id_tipo_exame` = 6);

-- Registros no prontuario que apontam para os resultados
INSERT INTO `registros_clinicos` (`id_paciente`, `id_autor`, `tipo`, `titulo`, `texto`, `id_exame_agendado`, `origem`, `registrado_em`)
SELECT r.`id_paciente`, r.`id_executante`, 'resultado_exame', CONCAT('Resultado: ', r.`nome_exame`), r.`conclusao`,
       r.`id_exame_agendado`, 'exame', r.`registrado_em`
FROM `resultados_exame` r
WHERE r.`id_paciente` = 1
  AND NOT EXISTS (SELECT 1 FROM `registros_clinicos` c WHERE c.`id_exame_agendado` = r.`id_exame_agendado` AND c.`tipo` = 'resultado_exame');
