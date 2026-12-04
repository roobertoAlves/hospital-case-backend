-- Fornecedores e compras: cadastro de fornecedores com vistoria e habilitacao, solicitacoes de
-- materiais feitas pela equipe clinica (inclusive para cirurgias), pedidos de compra apenas para
-- fornecedores habilitados, negociacao e conversa pelo portal do fornecedor e taxa da plataforma
-- (1% do valor aceito, paga pelo fornecedor). O recebimento do pedido gera a entrada no estoque e a
-- conta a pagar. Nomes e CNPJs de demonstracao sao ficticios.

CREATE TABLE IF NOT EXISTS `fornecedores` (
    `id_fornecedor` INT AUTO_INCREMENT PRIMARY KEY,
    `razao_social` VARCHAR(150) NOT NULL,
    `nome_fantasia` VARCHAR(120) DEFAULT NULL,
    `cnpj` CHAR(14) NOT NULL,
    `email` VARCHAR(150) NOT NULL,
    `telefone` VARCHAR(20) DEFAULT NULL,
    `cidade` VARCHAR(80) DEFAULT NULL,
    `uf` CHAR(2) DEFAULT NULL,
    `categorias` VARCHAR(255) DEFAULT NULL COMMENT 'Categorias de materiais que fornece, separadas por virgula',
    `prazo_entrega_dias` SMALLINT NOT NULL DEFAULT 7,
    `prazo_pagamento_dias` SMALLINT NOT NULL DEFAULT 30,
    `taxa_plataforma_pct` DECIMAL(5,2) NOT NULL DEFAULT 1.00 COMMENT 'Taxa cobrada do fornecedor sobre o valor aceito',
    `status` ENUM('pendente', 'em_vistoria', 'habilitado', 'suspenso', 'reprovado') NOT NULL DEFAULT 'pendente',
    `habilitado_ate` DATE DEFAULT NULL,
    `id_usuario` INT DEFAULT NULL COMMENT 'Acesso ao portal do fornecedor',
    `criado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `criado_por` INT DEFAULT NULL,
    UNIQUE KEY `uk_fornecedor_cnpj` (`cnpj`),
    UNIQUE KEY `uk_fornecedor_usuario` (`id_usuario`),
    INDEX `idx_fornecedor_status` (`status`),
    CONSTRAINT `fk_fornecedor_usuario` FOREIGN KEY (`id_usuario`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_fornecedor_prazo` CHECK (`prazo_entrega_dias` BETWEEN 0 AND 180 AND `prazo_pagamento_dias` BETWEEN 0 AND 180),
    CONSTRAINT `chk_fornecedor_taxa` CHECK (`taxa_plataforma_pct` BETWEEN 0 AND 20)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Cada vistoria guarda o checklist (JSON com os itens verificados) e o resultado.
CREATE TABLE IF NOT EXISTS `fornecedor_vistorias` (
    `id_vistoria` INT AUTO_INCREMENT PRIMARY KEY,
    `id_fornecedor` INT NOT NULL,
    `realizada_em` DATE NOT NULL,
    `resultado` ENUM('aprovada', 'pendencias', 'reprovada') NOT NULL,
    `checklist` JSON NOT NULL,
    `nota` TINYINT NOT NULL COMMENT 'Itens atendidos de 0 a 100',
    `observacoes` VARCHAR(1000) DEFAULT NULL,
    `valida_ate` DATE DEFAULT NULL,
    `registrado_por` INT DEFAULT NULL,
    `registrado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_vistoria_fornecedor` (`id_fornecedor`, `realizada_em`),
    CONSTRAINT `fk_vistoria_fornecedor` FOREIGN KEY (`id_fornecedor`) REFERENCES `fornecedores` (`id_fornecedor`) ON DELETE RESTRICT,
    CONSTRAINT `fk_vistoria_usuario` FOREIGN KEY (`registrado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_vistoria_nota` CHECK (`nota` BETWEEN 0 AND 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Pedido de material feito por medico ou enfermeiro (falta, reposicao ou cirurgia agendada).
CREATE TABLE IF NOT EXISTS `solicitacoes_materiais` (
    `id_solicitacao` INT AUTO_INCREMENT PRIMARY KEY,
    `id_material` INT DEFAULT NULL COMMENT 'NULL = item que ainda nao esta no catalogo',
    `descricao` VARCHAR(150) NOT NULL,
    `quantidade` DECIMAL(10,2) NOT NULL,
    `unidade` VARCHAR(20) NOT NULL DEFAULT 'un',
    `urgencia` ENUM('normal', 'urgente', 'cirurgia') NOT NULL DEFAULT 'normal',
    `necessario_ate` DATE DEFAULT NULL,
    `motivo` VARCHAR(500) NOT NULL,
    `status` ENUM('aberta', 'aprovada', 'em_compra', 'atendida', 'recusada') NOT NULL DEFAULT 'aberta',
    `resposta` VARCHAR(500) DEFAULT NULL,
    `id_pedido` INT DEFAULT NULL,
    `solicitado_por` INT NOT NULL,
    `solicitado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `respondido_por` INT DEFAULT NULL,
    `respondido_em` DATETIME DEFAULT NULL,
    INDEX `idx_solicitacao_status` (`status`, `urgencia`),
    CONSTRAINT `fk_solicitacao_material` FOREIGN KEY (`id_material`) REFERENCES `materiais` (`id_material`) ON DELETE RESTRICT,
    CONSTRAINT `fk_solicitacao_usuario` FOREIGN KEY (`solicitado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE RESTRICT,
    CONSTRAINT `fk_solicitacao_resposta` FOREIGN KEY (`respondido_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_solicitacao_qtd` CHECK (`quantidade` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `pedidos_compra` (
    `id_pedido` INT AUTO_INCREMENT PRIMARY KEY,
    `id_fornecedor` INT NOT NULL,
    `status` ENUM('rascunho', 'enviado', 'em_negociacao', 'aceito', 'recebido', 'recusado', 'cancelado') NOT NULL DEFAULT 'rascunho',
    `valor_total` DECIMAL(12,2) NOT NULL DEFAULT 0,
    `taxa_pct` DECIMAL(5,2) NOT NULL DEFAULT 1.00,
    `valor_taxa` DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Taxa da plataforma paga pelo fornecedor',
    `prazo_entrega_dias` SMALLINT NOT NULL DEFAULT 7,
    `entrega_prevista` DATE DEFAULT NULL,
    `observacoes` VARCHAR(1000) DEFAULT NULL,
    `motivo` VARCHAR(255) DEFAULT NULL COMMENT 'Motivo de recusa ou cancelamento',
    `id_lancamento` INT DEFAULT NULL COMMENT 'Conta a pagar criada no recebimento',
    `criado_por` INT DEFAULT NULL,
    `criado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `enviado_em` DATETIME DEFAULT NULL,
    `aceito_em` DATETIME DEFAULT NULL,
    `recebido_em` DATETIME DEFAULT NULL,
    INDEX `idx_pedido_status` (`status`),
    INDEX `idx_pedido_fornecedor` (`id_fornecedor`, `status`),
    CONSTRAINT `fk_pedido_fornecedor` FOREIGN KEY (`id_fornecedor`) REFERENCES `fornecedores` (`id_fornecedor`) ON DELETE RESTRICT,
    CONSTRAINT `fk_pedido_lancamento` FOREIGN KEY (`id_lancamento`) REFERENCES `lancamentos` (`id_lancamento`) ON DELETE SET NULL,
    CONSTRAINT `fk_pedido_usuario` FOREIGN KEY (`criado_por`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL,
    CONSTRAINT `chk_pedido_valores` CHECK (`valor_total` >= 0 AND `valor_taxa` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE `solicitacoes_materiais`
    ADD CONSTRAINT `fk_solicitacao_pedido` FOREIGN KEY (`id_pedido`) REFERENCES `pedidos_compra` (`id_pedido`) ON DELETE SET NULL;

-- preco_unitario = preco atual do pedido; preco_proposto = contraproposta do fornecedor ainda nao aceita.
CREATE TABLE IF NOT EXISTS `pedido_itens` (
    `id_item` INT AUTO_INCREMENT PRIMARY KEY,
    `id_pedido` INT NOT NULL,
    `id_material` INT NOT NULL,
    `quantidade` DECIMAL(10,2) NOT NULL,
    `preco_unitario` DECIMAL(10,2) NOT NULL,
    `preco_proposto` DECIMAL(10,2) DEFAULT NULL,
    UNIQUE KEY `uk_pedido_material` (`id_pedido`, `id_material`),
    CONSTRAINT `fk_item_pedido` FOREIGN KEY (`id_pedido`) REFERENCES `pedidos_compra` (`id_pedido`) ON DELETE CASCADE,
    CONSTRAINT `fk_item_material` FOREIGN KEY (`id_material`) REFERENCES `materiais` (`id_material`) ON DELETE RESTRICT,
    CONSTRAINT `chk_item_valores` CHECK (`quantidade` > 0 AND `preco_unitario` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `pedido_mensagens` (
    `id_mensagem` INT AUTO_INCREMENT PRIMARY KEY,
    `id_pedido` INT NOT NULL,
    `autor` ENUM('clinica', 'fornecedor', 'sistema') NOT NULL,
    `id_usuario` INT DEFAULT NULL,
    `texto` VARCHAR(2000) NOT NULL,
    `criado_em` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_mensagem_pedido` (`id_pedido`, `id_mensagem`),
    CONSTRAINT `fk_mensagem_pedido` FOREIGN KEY (`id_pedido`) REFERENCES `pedidos_compra` (`id_pedido`) ON DELETE CASCADE,
    CONSTRAINT `fk_mensagem_usuario` FOREIGN KEY (`id_usuario`) REFERENCES `usuarios` (`id_usuario`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Grupo e permissoes ---------------------------------------------------------------------------
INSERT INTO `grupos` (`nome`, `descricao`, `is_admin`)
SELECT 'fornecedor', 'Fornecedor: portal com os proprios pedidos, propostas e conversas', 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `grupos` WHERE `nome` = 'fornecedor');

INSERT INTO `permissoes` (`codigo`, `descricao`)
SELECT v.`codigo`, v.`descricao` FROM (
    SELECT 'financeiro.compras' AS `codigo`, 'Fornecedores, vistorias, pedidos de compra e solicitacoes de materiais' AS `descricao`
    UNION ALL SELECT 'compras.solicitar', 'Solicitar materiais em falta ou para cirurgias'
    UNION ALL SELECT 'portal.fornecedor', 'Usar o portal do fornecedor (so os proprios pedidos)'
) v WHERE NOT EXISTS (SELECT 1 FROM `permissoes` p WHERE p.`codigo` = v.`codigo`);

INSERT IGNORE INTO `grupos_permissoes` (`id_grupo`, `id_permissao`)
SELECT g.`id_grupo`, p.`id_permissao` FROM `grupos` g JOIN `permissoes` p
WHERE (g.`nome` = 'financeiro' AND p.`codigo` = 'financeiro.compras')
   OR (g.`nome` IN ('medico', 'enfermeiro') AND p.`codigo` = 'compras.solicitar')
   OR (g.`nome` = 'fornecedor' AND p.`codigo` = 'portal.fornecedor');

-- Demonstracao ---------------------------------------------------------------------------------
-- Acesso do fornecedor de demonstracao: fornecedor@hospital.local / fornecedor123
INSERT INTO `usuarios` (`nome`, `email`, `senha_hash`, `status`, `primeiro_acesso`)
SELECT 'MedSupri Distribuidora', 'fornecedor@hospital.local', '$2y$12$WsjGL3GZvqmEqC/L3g0Lx.YRCrkM4d5FE10Hdph6KIcTYw3nY6uiy', 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `usuarios` WHERE `email` = 'fornecedor@hospital.local');

INSERT IGNORE INTO `usuarios_grupos` (`id_usuario`, `id_grupo`)
SELECT u.`id_usuario`, g.`id_grupo` FROM `usuarios` u JOIN `grupos` g ON g.`nome` = 'fornecedor'
WHERE u.`email` = 'fornecedor@hospital.local';

INSERT IGNORE INTO `fornecedores` (`id_fornecedor`, `razao_social`, `nome_fantasia`, `cnpj`, `email`, `telefone`, `cidade`, `uf`, `categorias`,
    `prazo_entrega_dias`, `prazo_pagamento_dias`, `status`, `habilitado_ate`, `id_usuario`) VALUES
(1, 'MedSupri Distribuidora Hospitalar Ltda.', 'MedSupri', '12345678000195', 'fornecedor@hospital.local', '(11) 4000-1001', 'Guarulhos', 'SP',
    'Consumo, EPI, Curativo, Exame', 5, 30, 'habilitado', DATE_ADD(CURDATE(), INTERVAL 11 MONTH),
    (SELECT `id_usuario` FROM `usuarios` WHERE `email` = 'fornecedor@hospital.local')),
(2, 'FarmaLog Comércio de Medicamentos S.A.', 'FarmaLog', '23456781000129', 'vendas@farmalog.exemplo', '(11) 4000-2002', 'São Paulo', 'SP',
    'Medicamento, Consumo', 7, 28, 'habilitado', DATE_ADD(CURDATE(), INTERVAL 8 MONTH), NULL),
(3, 'Cirúrgica Paulista Produtos Médicos Ltda.', 'Cirúrgica Paulista', '34567892000129', 'contato@cirurgicapaulista.exemplo', '(11) 4000-3003', 'Santo André', 'SP',
    'Cirúrgico, Curativo', 10, 30, 'em_vistoria', NULL, NULL),
(4, 'Diagnóstica Insumos Laboratoriais Ltda.', 'Diagnóstica', '45678903000164', 'comercial@diagnostica.exemplo', '(19) 4000-4004', 'Campinas', 'SP',
    'Exame', 12, 30, 'pendente', NULL, NULL);

INSERT IGNORE INTO `fornecedor_vistorias` (`id_vistoria`, `id_fornecedor`, `realizada_em`, `resultado`, `checklist`, `nota`, `observacoes`, `valida_ate`) VALUES
(1, 1, DATE_SUB(CURDATE(), INTERVAL 1 MONTH), 'aprovada',
    '{"cnpj_ativo": true, "alvara_sanitario": true, "afe_anvisa": true, "responsavel_tecnico": true, "armazenamento": true, "rastreabilidade_lotes": true, "certidoes_negativas": true, "transporte": true}',
    100, 'Depósito climatizado, controle de lote e validade em sistema. Documentação em dia.', DATE_ADD(CURDATE(), INTERVAL 11 MONTH)),
(2, 2, DATE_SUB(CURDATE(), INTERVAL 4 MONTH), 'aprovada',
    '{"cnpj_ativo": true, "alvara_sanitario": true, "afe_anvisa": true, "responsavel_tecnico": true, "armazenamento": true, "rastreabilidade_lotes": true, "certidoes_negativas": true, "transporte": false}',
    88, 'Transporte terceirizado sem registro de temperatura; aceito para itens sem cadeia fria.', DATE_ADD(CURDATE(), INTERVAL 8 MONTH)),
(3, 3, DATE_SUB(CURDATE(), INTERVAL 6 DAY), 'pendencias',
    '{"cnpj_ativo": true, "alvara_sanitario": true, "afe_anvisa": false, "responsavel_tecnico": true, "armazenamento": true, "rastreabilidade_lotes": false, "certidoes_negativas": true, "transporte": true}',
    75, 'Falta a AFE da ANVISA e o controle de lote. Nova visita após o envio dos documentos.', NULL);

-- Pedidos de demonstracao: um em negociacao (com contraproposta) e um enviado aguardando resposta.
INSERT IGNORE INTO `pedidos_compra` (`id_pedido`, `id_fornecedor`, `status`, `valor_total`, `taxa_pct`, `prazo_entrega_dias`, `observacoes`,
    `criado_por`, `criado_em`, `enviado_em`) VALUES
(1, 1, 'em_negociacao', 0, 1.00, 5, 'Reposição de itens críticos do estoque.',
    (SELECT `id_usuario` FROM `usuarios` WHERE `email` = 'financeiro@hospital.local'), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(2, 2, 'enviado', 0, 1.00, 7, 'Soro para o mês.',
    (SELECT `id_usuario` FROM `usuarios` WHERE `email` = 'financeiro@hospital.local'), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY));

INSERT IGNORE INTO `pedido_itens` (`id_pedido`, `id_material`, `quantidade`, `preco_unitario`, `preco_proposto`)
SELECT 1, m.`id_material`, v.`qtd`, m.`custo_unitario`, v.`proposto` FROM (
    SELECT 'Máscara N95' AS `nome`, 60 AS `qtd`, 4.60 AS `proposto`
    UNION ALL SELECT 'Eletrodo descartável para ECG', 300, 0.66
    UNION ALL SELECT 'Atadura de crepe 10 cm', 40, NULL
) v JOIN `materiais` m ON m.`nome` = v.`nome`;

INSERT IGNORE INTO `pedido_itens` (`id_pedido`, `id_material`, `quantidade`, `preco_unitario`)
SELECT 2, m.`id_material`, 260, m.`custo_unitario` FROM `materiais` m WHERE m.`nome` = 'Soro fisiológico 0,9% 500 ml';

UPDATE `pedidos_compra` p SET p.`valor_total` = (SELECT COALESCE(SUM(i.`quantidade` * i.`preco_unitario`), 0) FROM `pedido_itens` i WHERE i.`id_pedido` = p.`id_pedido`)
WHERE p.`id_pedido` IN (1, 2) AND p.`valor_total` = 0;

INSERT IGNORE INTO `pedido_mensagens` (`id_mensagem`, `id_pedido`, `autor`, `id_usuario`, `texto`, `criado_em`) VALUES
(1, 1, 'sistema', NULL, 'Pedido enviado ao fornecedor.', DATE_SUB(NOW(), INTERVAL 2 DAY)),
(2, 1, 'fornecedor', (SELECT `id_usuario` FROM `usuarios` WHERE `email` = 'fornecedor@hospital.local'),
    'Bom dia! Conseguimos baixar a N95 para R$ 4,60 e o eletrodo para R$ 0,66 se o pedido for fechado até sexta. Entrega em 5 dias úteis.', DATE_SUB(NOW(), INTERVAL 1 DAY)),
(3, 1, 'sistema', NULL, 'O fornecedor enviou uma contraproposta.', DATE_SUB(NOW(), INTERVAL 1 DAY)),
(4, 2, 'sistema', NULL, 'Pedido enviado ao fornecedor.', DATE_SUB(NOW(), INTERVAL 1 DAY));

-- Solicitacoes da equipe clinica
INSERT IGNORE INTO `solicitacoes_materiais` (`id_solicitacao`, `id_material`, `descricao`, `quantidade`, `unidade`, `urgencia`, `necessario_ate`, `motivo`, `status`, `solicitado_por`, `solicitado_em`)
SELECT v.`id`, m.`id_material`, v.`descricao`, v.`qtd`, v.`unidade`, v.`urgencia`, v.`ate`, v.`motivo`, v.`status`, u.`id_usuario`, v.`em`
FROM (
    SELECT 1 AS `id`, 'Fio de sutura nylon 4-0' AS `nome`, 'Fio de sutura nylon 4-0' AS `descricao`, 24 AS `qtd`, 'un' AS `unidade`, 'cirurgia' AS `urgencia`,
        DATE_ADD(CURDATE(), INTERVAL 9 DAY) AS `ate`, 'Pequenas cirurgias agendadas para a próxima semana (exérese de lesões).' AS `motivo`, 'aberta' AS `status`,
        'medico@hospital.local' AS `email`, DATE_SUB(NOW(), INTERVAL 3 HOUR) AS `em`
    UNION ALL SELECT 2, 'Máscara N95', 'Máscara N95', 40, 'un', 'urgente', DATE_ADD(CURDATE(), INTERVAL 2 DAY),
        'Acabou a N95 na sala de isolamento respiratório.', 'em_compra', 'enfermeiro@hospital.local', DATE_SUB(NOW(), INTERVAL 3 DAY)
    UNION ALL SELECT 3, NULL, 'Kit de curativo a vácuo', 2, 'kit', 'normal', DATE_ADD(CURDATE(), INTERVAL 20 DAY),
        'Paciente com ferida crônica em acompanhamento ambulatorial.', 'aberta', 'enfermeiro@hospital.local', DATE_SUB(NOW(), INTERVAL 1 DAY)
) v JOIN `usuarios` u ON u.`email` = v.`email` LEFT JOIN `materiais` m ON m.`nome` = v.`nome`;

UPDATE `solicitacoes_materiais` SET `id_pedido` = 1 WHERE `id_solicitacao` = 2 AND `id_pedido` IS NULL;
