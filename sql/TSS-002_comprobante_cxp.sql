-- TSS-002 (adicional): comprobante de pago opcional en los pagos de Cuentas por Pagar.
-- Cada transacción de pago guarda su propio comprobante, así cada abono conserva el suyo.
-- Idempotente: se puede ejecutar más de una vez.

ALTER TABLE "Transacciones" ADD COLUMN IF NOT EXISTS comprobante_pago_url VARCHAR(255);

-- Verificación: debe devolver una fila (comprobante_pago_url, character varying, 255).
SELECT column_name, data_type, character_maximum_length
FROM information_schema.columns
WHERE table_name = 'Transacciones'
  AND column_name = 'comprobante_pago_url';
