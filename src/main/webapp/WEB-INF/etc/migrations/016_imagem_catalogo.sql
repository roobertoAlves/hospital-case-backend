-- Imagem ilustrativa por exame do catalogo. O administrador envia a imagem (multipart/form-data);
-- o arquivo fica em WEB-INF/storage/uploads/catalogo em Base64, fora de qualquer pasta publica, e
-- so e lido pelo Servlet GET /api/exam-catalog/{id}/image (exige sessao).
-- imagem_arquivo = nome do arquivo guardado; "demo:<arquivo>" aponta para as imagens de
-- demonstracao em WEB-INF/etc/demo-catalogo (licencas em tools/demo-assets/CREDITOS.md).

ALTER TABLE `tipos_exame`
    ADD COLUMN IF NOT EXISTS `imagem_arquivo` VARCHAR(120) DEFAULT NULL COMMENT 'Arquivo da imagem (Base64) ou demo:<arquivo>',
    ADD COLUMN IF NOT EXISTS `imagem_mime` VARCHAR(40) DEFAULT NULL;

UPDATE `tipos_exame` SET `imagem_arquivo` = 'demo:raio-x-torax-pa.jpg', `imagem_mime` = 'image/jpeg' WHERE `codigo` = 'IMG-001' AND `imagem_arquivo` IS NULL;
UPDATE `tipos_exame` SET `imagem_arquivo` = 'demo:raio-x-joelho.jpg', `imagem_mime` = 'image/jpeg' WHERE `codigo` = 'IMG-004' AND `imagem_arquivo` IS NULL;
UPDATE `tipos_exame` SET `imagem_arquivo` = 'demo:ecg-12-derivacoes.jpg', `imagem_mime` = 'image/jpeg' WHERE `codigo` = 'CAR-001' AND `imagem_arquivo` IS NULL;
UPDATE `tipos_exame` SET `imagem_arquivo` = 'demo:hemograma-tubos.jpg', `imagem_mime` = 'image/jpeg' WHERE `codigo` = 'LAB-001' AND `imagem_arquivo` IS NULL;
UPDATE `tipos_exame` SET `imagem_arquivo` = 'demo:mamografia.jpg', `imagem_mime` = 'image/jpeg' WHERE `codigo` = 'IMG-011' AND `imagem_arquivo` IS NULL;
UPDATE `tipos_exame` SET `imagem_arquivo` = 'demo:tomografia-cranio.jpg', `imagem_mime` = 'image/jpeg' WHERE `codigo` = 'IMG-013' AND `imagem_arquivo` IS NULL;
