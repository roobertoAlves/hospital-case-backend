-- Prontuario conectado: qualquer profissional que atendeu o paciente (consulta, triagem,
-- exame, vacina) acrescenta registros ao prontuario; acesso de emergencia ("quebra de vidro")
-- com justificativa, prazo e auditoria; historico de acessos consultavel por item.

CREATE TABLE IF NOT EXISTS `registros_clinicos` (
    `id_registro` INT AUTO_INCREMENT PRIMARY KEY,
    `id_paciente` INT NOT NULL,
    `id_autor` INT NOT NULL COMMENT 'Profissional que registrou',
    `tipo` ENUM('nota', 'resultado_exame', 'medicamento', 'procedimento', 'alergia', 'vacina', 'outro') NOT NULL,
    `titulo` VARCHAR(150) NOT NULL,
    `texto` TEXT DEFAULT NULL,
    `medicamento` VARCHAR(150) DEFAULT NULL,
    `dose` VARCHAR(60) DEFAULT NULL,
    `via` VARCHAR(40) DEFAULT NULL,
    `frequencia` VARCHAR(80) DEFAULT NULL,
    `id_consulta` INT DEFAULT NULL COMMENT 'Atendimento de origem, quando houver',
    `id_exame_agendado` INT DEFAULT NULL COMMENT 'Exame realizado que originou o registro',
    `origem` ENUM('consulta', 'triagem', 'exame', 'vacina', 'emergencia', 'avulso') NOT NULL DEFAULT 'avulso',
    `registrado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_registro_paciente` (`id_paciente`, `registrado_em`),
    INDEX `idx_registro_autor` (`id_autor`, `registrado_em`),
    CONSTRAINT `fk_registro_paciente` FOREIGN KEY (`id_paciente`) REFERENCES `pacientes` (`id_paciente`) ON DELETE RESTRICT,
    CONSTRAINT `fk_registro_autor` FOREIGN KEY (`id_autor`) REFERENCES `profissionais` (`id_profissional`) ON DELETE RESTRICT,
    CONSTRAINT `fk_registro_consulta` FOREIGN KEY (`id_consulta`) REFERENCES `consultas` (`id_consulta`) ON DELETE RESTRICT,
    CONSTRAINT `fk_registro_exame` FOREIGN KEY (`id_exame_agendado`) REFERENCES `exames_agendados` (`id_exame_agendado`) ON DELETE RESTRICT,
    CONSTRAINT `chk_registro_medicamento` CHECK (`tipo` <> 'medicamento' OR `medicamento` IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

DROP TRIGGER IF EXISTS `trg_registro_clinico_imutavel`;
CREATE TRIGGER `trg_registro_clinico_imutavel` BEFORE UPDATE ON `registros_clinicos`
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Registro clinico nao pode ser alterado; registre um novo.';

DROP TRIGGER IF EXISTS `trg_registro_clinico_sem_exclusao`;
CREATE TRIGGER `trg_registro_clinico_sem_exclusao` BEFORE DELETE ON `registros_clinicos`
FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Registro clinico nao pode ser excluido.';

CREATE TABLE IF NOT EXISTS `acessos_emergencia` (
    `id_acesso` INT AUTO_INCREMENT PRIMARY KEY,
    `id_profissional` INT NOT NULL,
    `id_paciente` INT NOT NULL,
    `justificativa` VARCHAR(500) NOT NULL,
    `inicio` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `expira_em` DATETIME NOT NULL,
    `revisado_por` INT DEFAULT NULL COMMENT 'Administrador que conferiu o acesso',
    `revisado_em` DATETIME DEFAULT NULL,
    `parecer` ENUM('pendente', 'justificado', 'indevido') NOT NULL DEFAULT 'pendente',
    INDEX `idx_emergencia_profissional` (`id_profissional`, `id_paciente`, `expira_em`),
    INDEX `idx_emergencia_parecer` (`parecer`, `inicio`),
    CONSTRAINT `fk_emergencia_profissional` FOREIGN KEY (`id_profissional`) REFERENCES `profissionais` (`id_profissional`) ON DELETE RESTRICT,
    CONSTRAINT `fk_emergencia_paciente` FOREIGN KEY (`id_paciente`) REFERENCES `pacientes` (`id_paciente`) ON DELETE RESTRICT,
    CONSTRAINT `fk_emergencia_revisor` FOREIGN KEY (`revisado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_emergencia_prazo` CHECK (`expira_em` > `inicio`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `permissoes` (`codigo`, `descricao`)
SELECT v.`codigo`, v.`descricao` FROM (
    SELECT 'prontuario.registrar' AS `codigo`, 'Acrescentar registros ao prontuario do paciente atendido' AS `descricao`
    UNION ALL SELECT 'prontuario.emergencia', 'Abrir prontuario sem vinculo, com justificativa (quebra de vidro)'
    UNION ALL SELECT 'auditoria.acessos.view', 'Ver quem acessou cada parte do prontuario (sem o conteudo clinico)'
    UNION ALL SELECT 'emergencia.revisar', 'Revisar acessos de emergencia ao prontuario'
) v WHERE NOT EXISTS (SELECT 1 FROM `permissoes` p WHERE p.`codigo` = v.`codigo`);

INSERT IGNORE INTO `grupos_permissoes` (`id_grupo`, `id_permissao`)
SELECT g.`id_grupo`, p.`id_permissao` FROM `grupos` g JOIN `permissoes` p
WHERE (g.`nome` = 'medico' AND p.`codigo` IN ('prontuario.registrar', 'prontuario.emergencia', 'auditoria.acessos.view'))
   OR (g.`nome` = 'enfermeiro' AND p.`codigo` IN ('prontuario.registrar', 'auditoria.acessos.view'))
   OR (g.`nome` = 'admin' AND p.`codigo` IN ('emergencia.revisar', 'auditoria.acessos.view'));

-- Demonstracao: registros de outros profissionais no prontuario da Ana (paciente 1)
INSERT INTO `registros_clinicos` (`id_paciente`, `id_autor`, `tipo`, `titulo`, `texto`, `medicamento`, `dose`, `via`, `frequencia`, `origem`, `registrado_em`)
SELECT 1, e.`id_profissional`, 'medicamento', 'Dipirona administrada na sala de medicação', 'Paciente com cefaleia; sem reação.',
       'Dipirona sódica', '1 g', 'Intravenosa', 'Dose única', 'triagem', DATE_SUB(NOW(), INTERVAL 40 DAY)
FROM `enfermeiros` e ORDER BY e.`id_profissional` LIMIT 1;

INSERT INTO `registros_clinicos` (`id_paciente`, `id_autor`, `tipo`, `titulo`, `texto`, `origem`, `registrado_em`)
SELECT 1, m.`id_profissional`, 'nota', 'Parecer da cardiologia', 'ECG sem alterações isquêmicas. Manter acompanhamento anual.',
       'consulta', DATE_SUB(NOW(), INTERVAL 20 DAY)
FROM `medicos` m JOIN `medico_especialidades` me ON me.`id_profissional` = m.`id_profissional`
WHERE me.`id_especialidade` = 2 ORDER BY m.`id_profissional` LIMIT 1;
