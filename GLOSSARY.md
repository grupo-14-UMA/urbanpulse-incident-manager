# UrbanPulse

Plataforma para comunicar, gestionar y analizar incidencias urbanas en Málaga, enriquecidas con datos de contexto de la ciudad.

## Lenguaje

En el código se usa el término en inglés que aparece entre paréntesis.

### Incidencias

**Incidencia** (`Incident`):
Problema único en la vía o el espacio público, con localización y estado. Es la entidad central del dominio: agrupa uno o más reportes y es lo que el operador valida, prioriza y asigna. Su título, su descripción, su localización y su categoría son los del reporte con el que se creó.
_Evitar_: aviso, ticket

**Reporte** (`Report`):
Lo que un ciudadano envía sobre un problema: su texto, su localización, la categoría que propone, sus fotografías y la fecha. Pertenece a una sola incidencia. Un ciudadano nunca ve la descripción ni las fotografías del reporte de otro.
_Evitar_: aviso, voto, incidencia (cuando se habla de lo que envió un ciudadano)

**Sumarse**:
Enviar un reporte a una incidencia abierta que ya existe, en lugar de crear una nueva. Lo decide el ciudadano, que elige entre las incidencias cercanas. Solo puede tener un reporte en cada incidencia al sumarse.
_Evitar_: votar, unirse, fusionar

**Fusionar** (`merge`):
Pasar todos los reportes de una incidencia a otra porque las dos son el mismo problema. Lo decide el operador. La que recibe los reportes conserva sus datos y su estado; la otra queda **Fusionada** y apunta a ella.
_Evitar_: unir, combinar, sumarse

**Separar** (`split`):
Sacar un reporte de una incidencia y crear con él una nueva, porque es otro problema. Lo decide el operador. La incidencia original conserva sus datos, y su único reporte no se puede separar.
_Evitar_: dividir, deshacer la fusión

**Incidencia cercana**:
Incidencia abierta a 200 m como máximo de la localización de un reporte. La distancia se mide desde el problema, no desde donde está el ciudadano.
_Evitar_: duplicado, incidencia similar

**Localización** (`Location`):
Punto del mapa donde está el problema de un reporte o de una incidencia, expresado en coordenadas. Es distinta de la posición del ciudadano, que como mucho sirve para proponerla.
_Evitar_: posición, ubicación, punto

**Estado** (`Status`):
Fase del ciclo de vida en la que se encuentra una incidencia ([ADR-0019](docs/adr/0019-ciclo-de-vida-de-la-incidencia.md)). Toda incidencia empieza en **Registrada** (`REPORTED`), el estado que tiene en cuanto el ciudadano la registra. Después puede ser **Validada** (`VALIDATED`, un operador comprobó que es un problema real), **Rechazada** (`REJECTED`, un operador la descartó con un motivo; es final), **Asignada** (`ASSIGNED`, un operador la encargó a un técnico), **En curso** (`IN_PROGRESS`, el técnico asignado empezó el trabajo), **Resuelta** (`RESOLVED`, el técnico asignado la terminó con una nota; es final) o **Fusionada** (`MERGED`, un operador pasó sus reportes a otra incidencia; es final).
_Evitar_: situación, fase

**Prioridad** (`Priority`):
Urgencia con la que hay que atender una incidencia: Baja (`LOW`), Media (`MEDIUM`), Alta (`HIGH`) o Urgente (`URGENT`). La fija el operador, de forma manual y opcional, junto con una **Justificación** también opcional que explica el motivo. Una incidencia sin prioridad está «sin prioridad».
_Evitar_: urgencia, importancia

**Asignación** (`Assignment`):
Técnico responsable de una incidencia, elegido por un operador. Una incidencia asignada no se reasigna.
_Evitar_: encargo, derivación

**Historial de estados** (`StatusChange`):
Registro de cada cambio de estado de una incidencia: de qué estado a cuál, quién (por su rol, nunca por su nombre ante el ciudadano), cuándo y con qué motivo o nota. La primera entrada es el registro de la incidencia por el ciudadano que envió su primer reporte, o por el operador que lo separó de otra.
_Evitar_: log, auditoría

**Motivo de rechazo**:
Explicación obligatoria que escribe el operador al rechazar una incidencia, para que el ciudadano sepa por qué se descartó.

**Nota de resolución**:
Explicación obligatoria que escribe el técnico al resolver una incidencia y que documenta el trabajo hecho.

**Fecha de registro** (`createdAt`):
Instante en que se registra una incidencia con su primer reporte, el mismo en el que pasa a **Registrada**. Si nace al separar un reporte, es el de la separación, y el reporte conserva su propia fecha. Se refiere al mismo momento para cualquier cliente, esté donde esté.
_Evitar_: fecha de creación, fecha de alta

**Fecha de resolución** (`resolvedAt`):
Instante en que el técnico asignado resuelve una incidencia. Las demás incidencias no la tienen.
_Evitar_: fecha de cierre, fecha de fin

**Indicadores** (`DashboardIndicators`):
Cifras que resumen el estado del servicio, como las incidencias abiertas o el tiempo medio de resolución. El operador ve las de todas las incidencias y el técnico, las de las que tiene asignadas.
_Evitar_: métricas (son las de la aplicación), estadísticas

**Categoría** (`Category`):
Tipo de problema al que pertenece una incidencia. El ciudadano la propone en su reporte, y es opcional.
_Evitar_: tipo, clase

**Fotografía adjunta** (`Attachment`):
Imagen que un ciudadano adjunta a su reporte, o el técnico a la incidencia que tiene asignada. La API valida el fichero, guarda su contenido en un servicio externo y conserva sus metadatos y referencia para mostrarla después.
_Evitar_: archivo (sin más), imagen (sin contexto)

**Contexto** (`IncidentContext`):
Elementos urbanos cercanos y tiempo que hacía cuando se registró una incidencia. Es una instantánea: no cambia aunque después cambien los datos de la ciudad. Está pendiente (`PENDING`) mientras se pide el tiempo, completo (`COMPLETE`) cuando lo tiene y parcial (`PARTIAL`) si no se pudo obtener.
_Evitar_: entorno, enriquecimiento

**Elemento urbano** (`DatasetFeature`):
Objeto o suceso de la ciudad con localización, publicado en un conjunto de datos abiertos: un contenedor, un corte de tráfico.
_Evitar_: activo, punto de interés

**Conjunto de datos** (`Dataset`):
Colección de elementos urbanos del portal de datos abiertos de Málaga que UrbanPulse copia y recarga con su propia frecuencia.
_Evitar_: fuente, capa

### Infraestructura

**Evento** (`Event`):
Hecho que ya ocurrió sobre una incidencia o un reporte, con quién lo hizo y cuándo, que se comunica a los demás servicios. No se modifica.
_Evitar_: mensaje, notificación, comando

**Evento pendiente**:
Evento guardado que el broker todavía no ha confirmado. Espera en la bandeja de salida hasta que se publica.
_Evitar_: evento fallido

**Bandeja de salida** (`Outbox`):
Lugar donde se guarda cada evento junto con el cambio que describe, hasta que se publica.
_Evitar_: cola

**Broker de eventos**:
Sistema de mensajería que recibe eventos de un publicador y los distribuye a los consumidores correspondientes.

**Entrada de auditoría** (`AuditEntry`):
Registro inmutable de un evento del sistema, con su tipo, incidencia, actor, instante de origen y valores anteriores y posteriores.

**Servicio de auditoría** (`audit`):
Servicio que consume todos los eventos del sistema y permite consultar el registro y la cronología de una incidencia.

**Caché**:
Almacenamiento temporal de datos que pueden volver a obtenerse, para reducir el coste o la latencia de las lecturas repetidas.

### Actores

**Usuario** (`User`):
Persona con cuenta en UrbanPulse. Tiene un único rol, que decide qué puede hacer.
_Evitar_: cuenta, perfil

**Rol** (`Role`):
Papel que desempeña un usuario en UrbanPulse: ciudadano, operador, técnico, administrador, auditor o analista.
_Evitar_: perfil, tipo de usuario

**Ciudadano** (`Citizen`):
Persona que envía reportes y sigue el estado de sus incidencias.
_Evitar_: vecino, cliente, usuario (sin más)

**Operador** (`Operator`):
Personal municipal que valida, rechaza, prioriza, asigna y fusiona incidencias, y separa sus reportes.
_Evitar_: gestor, moderador

**Técnico** (`Technician`):
Personal que ejecuta la actuación sobre una incidencia asignada y documenta su resolución.
_Evitar_: operario, trabajador

**Administrador** (`Administrator`):
Personal municipal responsable de la configuración de UrbanPulse, que también consulta el registro de auditoría.
_Evitar_: admin, superusuario

**Auditor** (`Auditor`):
Personal municipal que consulta y analiza el registro de auditoría, sin intervenir en las incidencias.
_Evitar_: analista, inspector

**Analista** (`Analyst`):
Personal municipal que estudia indicadores y patrones de las incidencias en la ciudad.
_Evitar_: analizador

### Clientes

**Aplicación móvil** (`mobile`):
Cliente que usan el ciudadano y el técnico, pensado para usarse en la calle.
_Evitar_: frontend, app (sin más)

**Panel de gestión** (`web`):
Cliente web que usan el operador, el administrador, el auditor y el analista.
_Evitar_: dashboard, backoffice, portal, frontend

**Gateway de API** (`API gateway`):
Punto de entrada que recibe las llamadas de la app móvil y del panel y las enruta al servicio correspondiente. En UrbanPulse lo implementa Nginx, que también sirve el panel web.
_Evitar_: proxy (sin contexto), balanceador
