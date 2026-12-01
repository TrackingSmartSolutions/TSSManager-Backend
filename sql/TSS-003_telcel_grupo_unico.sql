-- =============================================================================
-- TSS-003: Telcel en un solo grupo
-- Mueve todas las SIM Telcel de TSS (tarifas POR_SEGUNDO y SIN_LIMITE) al grupo 97.
-- Aplicar ANTES de desplegar el JAR. Es idempotente: se puede ejecutar más de una vez.
-- No cambia el esquema de "SIMs" ni el campo principal (se conserva sin usarse).
-- =============================================================================

BEGIN;

-- 0. Precondición: el grupo 97 solo puede tener SIM Telcel de TSS
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM "SIMs"
             WHERE grupo = 97
               AND NOT (tarifa IN ('POR_SEGUNDO', 'SIN_LIMITE') AND responsable = 'TSS')) THEN
    RAISE EXCEPTION 'TSS-003: el grupo 97 tiene SIM que no son Telcel de TSS. No se aplicó nada.';
  END IF;
END $$;

-- 1. Respaldo del grupo y el campo principal originales, para poder revertir (una sola vez por SIM)
CREATE TABLE IF NOT EXISTS "SIMs_respaldo_tss003" (
  sim_id        INTEGER PRIMARY KEY,
  grupo         INTEGER,
  principal     TEXT,
  respaldado_en TIMESTAMP NOT NULL DEFAULT now()
);

INSERT INTO "SIMs_respaldo_tss003" (sim_id, grupo, principal)
SELECT id, grupo, principal
FROM "SIMs"
WHERE tarifa IN ('POR_SEGUNDO', 'SIN_LIMITE')
  AND responsable = 'TSS'
  AND grupo IS DISTINCT FROM 97
ON CONFLICT (sim_id) DO NOTHING;

-- 2. Reasignación (no toca el campo principal)
UPDATE "SIMs"
SET grupo = 97
WHERE tarifa IN ('POR_SEGUNDO', 'SIN_LIMITE')
  AND responsable = 'TSS'
  AND grupo IS DISTINCT FROM 97;

COMMIT;

-- =============================================================================
-- Verificación
-- =============================================================================

-- 1. Telcel de TSS fuera del grupo 97 (esperado: 0)
SELECT COUNT(*) AS telcel_tss_fuera_del_97
FROM "SIMs"
WHERE tarifa IN ('POR_SEGUNDO', 'SIN_LIMITE')
  AND responsable = 'TSS'
  AND grupo IS DISTINCT FROM 97;

-- 2. Distribución final (esperado: Telcel TSS solo en 97, CLIENTE en 99, M2M en 0, Movistar en 98)
SELECT grupo, tarifa, responsable, COUNT(*) AS sims
FROM "SIMs"
GROUP BY grupo, tarifa, responsable
ORDER BY grupo, tarifa, responsable;

-- 3. SIM respaldadas (las que cambiaron de grupo)
SELECT COUNT(*) AS sims_respaldadas FROM "SIMs_respaldo_tss003";

-- =============================================================================
-- Reversión (solo si hace falta; regresa el grupo original de las SIM movidas)
-- =============================================================================
-- UPDATE "SIMs" s SET grupo = r.grupo FROM "SIMs_respaldo_tss003" r WHERE s.id = r.sim_id;
