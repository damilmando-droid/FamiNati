# Fami Nati — revisión 23/12/2026

## Cambio aplicado

- Se corrigió `TicketSalesRepository.deleteDocumentsInBatches()`.
- Los lotes de limpieza de boletas y pagos continúan siendo secuenciales y de máximo 10 documentos.
- La limpieza ahora se detiene en el primer lote que falla.
- El repositorio ya no informa que la eliminación terminó correctamente si uno o más lotes no se confirmaron.
- El mensaje de error indica cuántos documentos secundarios se eliminaron, qué lote falló y cuántos podrían quedar pendientes.
- La transacción previa que elimina la venta/actividad y registra el movimiento compensatorio de caja no se repite automáticamente si falla la limpieza secundaria.

## Importante

Este cambio no modifica `firestore.rules` ni altera los importes de caja. Si la limpieza secundaria falla después de la transacción principal, la venta ya estará eliminada y la caja ya estará ajustada; el mensaje advierte que no se debe volver a registrar la devolución.

## Validación pendiente en Android Studio y Firebase

1. Compilar el proyecto.
2. Crear una venta de boletas de prueba sin recaudo y eliminarla.
3. Crear una venta con pagos, cerrarla y eliminarla con el medio de devolución correspondiente.
4. Verificar en Firestore que desaparezcan la venta, sus boletas y sus pagos.
5. Revisar los movimientos de caja y confirmar que exista un único movimiento compensatorio.
6. En un entorno de pruebas, provocar un rechazo de permisos en un lote secundario y comprobar que la aplicación muestre el error parcial, sin reportar éxito.

No se ejecutó una compilación Gradle ni pruebas contra Firebase en este entorno.
