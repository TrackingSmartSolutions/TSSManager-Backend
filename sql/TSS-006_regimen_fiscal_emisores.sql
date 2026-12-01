-- =============================================================================
-- TSS-006: régimen fiscal del emisor (clave SAT)
-- Define si el emisor es persona física o moral para el cálculo de impuestos.
-- Aplicar ANTES de desplegar el JAR. Es idempotente: se puede ejecutar más de una vez.
-- =============================================================================

BEGIN;

-- 1. Columna nueva (sin NOT NULL; la obligatoriedad la valida el sistema)
ALTER TABLE "Emisores" ADD COLUMN IF NOT EXISTS regimen_fiscal VARCHAR(10);

-- 2. Régimen de los emisores de producción (según sus constancias). Solo llena los vacíos.
--    Cada UPDATE exige el id y un segundo dato, para no tocar otro emisor si los ids no coinciden.

-- id 1, Tracking Smart Solutions (RFC genérico): 616 Sin obligaciones fiscales
UPDATE "Emisores" SET regimen_fiscal = '616'
WHERE id = 1 AND rfc IN ('XAXX010101000', 'XEXX010101000') AND regimen_fiscal IS NULL;

-- id 2, Nayely Campos Medina: 626 RESICO Persona Física
UPDATE "Emisores" SET regimen_fiscal = '626'
WHERE id = 2 AND nombre ILIKE '%Nayely%Campos%' AND regimen_fiscal IS NULL;

-- id 5, IT Smart Geo Solutions: 601 General de Ley Personas Morales
UPDATE "Emisores" SET regimen_fiscal = '601'
WHERE id = 5 AND nombre ILIKE '%Smart Geo%' AND regimen_fiscal IS NULL;

COMMIT;

-- =============================================================================
-- Verificación
-- =============================================================================

-- 1. Régimen de cada emisor (esperado en producción: 1 = 616, 2 = 626, 5 = 601)
SELECT id, nombre, length(rfc) AS largo_rfc, regimen_fiscal FROM "Emisores" ORDER BY id;

-- 2. Emisores sin régimen (esperado: 0). Si hay alguno, capturar su régimen en el catálogo de
--    emisores antes de generar solicitudes de factura con él.
SELECT COUNT(*) AS emisores_sin_regimen FROM "Emisores" WHERE regimen_fiscal IS NULL OR regimen_fiscal = '';
