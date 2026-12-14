-- Verificacao publica de documentos emitidos (receitas, atestados, encaminhamentos e laudos).
-- Cada documento recebe um codigo aleatorio de 12 caracteres na primeira vez em que e exibido ou impresso.
-- Quem recebe o papel (farmacia, empresa, outro servico) confere o codigo ou o QR na pagina publica,
-- que mostra so o minimo: tipo, data, situacao, emissor e iniciais do paciente (sem dados clinicos).

CREATE TABLE IF NOT EXISTS `documentos_verificacao` (
    `id_verificacao` INT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    `codigo` CHAR(12) NOT NULL,
    `tipo` ENUM('receita', 'atestado', 'encaminhamento', 'laudo') NOT NULL,
    `id_referencia` INT NOT NULL,
    `criado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `consultas` INT NOT NULL DEFAULT 0,
    `ultima_consulta` DATETIME DEFAULT NULL,
    UNIQUE KEY `uk_verificacao_codigo` (`codigo`),
    UNIQUE KEY `uk_verificacao_documento` (`tipo`, `id_referencia`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
