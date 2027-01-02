workspace "UrbanPulse" "Modelo C4" {

    model {
        ciudadano = person "Ciudadano" "Registra incidencias y consulta su estado"
        operador = person "Operador municipal" "Valida, prioriza y asigna incidencias"
        tecnico = person "Técnico" "Resuelve las incidencias asignadas"
        administrador = person "Administrador" "Gestiona usuarios, roles y configuración, y consulta el registro de auditoría"
        auditor = person "Auditor" "Consulta y analiza el registro de auditoría"
        analista = person "Analista" "Consulta indicadores e informes"

        sistema = softwareSystem "Sistema" "UrbanPulse: gestión inteligente de incidencias urbanas" {
            mobile = container "Aplicación móvil" "Registro y seguimiento de incidencias y trabajos asignados, para ciudadanos y técnicos" "React Native / Expo"
            web = container "Panel de gestión" "Validación, asignación, configuración y análisis, para operadores, administradores, auditores y analistas" "React / Vite / Leaflet"
            gateway = container "Nginx" "Sirve el panel y enruta la API a cada servicio" "Nginx"
            api = container "Backend API" "Lógica de negocio y acceso a datos" "Spring Boot"
            db = container "PostgreSQL" "Almacena incidencias, usuarios y auditoría" "PostgreSQL" "Database"
            audit = container "Servicio de auditoría" "Guarda un registro inmutable de los eventos y permite consultarlo" "Spring Boot"
            dbAudit = container "PostgreSQL de auditoría" "Almacena las entradas de auditoría, particionadas por mes" "PostgreSQL" "Database"
            contexto = container "Servicio de contexto" "Guarda los elementos urbanos cercanos a cada incidencia y el tiempo que hacía" "Spring Boot"
            dbContexto = container "PostgreSQL de contexto" "Almacena los datos abiertos y el contexto de las incidencias" "PostgreSQL / PostGIS" "Database"
            rabbitmq = container "RabbitMQ" "Broker de eventos, con datos persistentes" "RabbitMQ"
            redis = container "Redis" "Caché de los indicadores del dashboard y del tiempo, limitada a 128 MB" "Redis"
            prometheus = container "Prometheus" "Recoge métricas del backend, los servicios de contexto y auditoría y RabbitMQ en el perfil Compose observability" "Prometheus"
            alloy = container "Alloy" "Lee los logs de los contenedores en el perfil Compose observability" "Grafana Alloy"
            loki = container "Loki" "Almacena los logs durante 7 días en el perfil Compose observability" "Grafana Loki"
            grafana = container "Grafana" "Consulta métricas y logs en el perfil Compose observability" "Grafana"
        }

        datosAbiertos = softwareSystem "Datos Abiertos Málaga" "datosabiertos.malaga.eu" "Externo"
        openWeather = softwareSystem "OpenWeatherMap" "API meteorológica" "Externo"
        cloudinary = softwareSystem "Cloudinary" "Almacena las fotografías con acceso restringido" "Externo"

        ciudadano -> mobile "Registra y consulta incidencias"
        tecnico -> mobile "Resuelve trabajos asignados"
        operador -> web "Valida, prioriza y asigna incidencias"
        administrador -> web "Administra y consulta el registro de auditoría"
        auditor -> web "Consulta el registro de auditoría"
        analista -> web "Consulta indicadores e informes"

        contexto -> datosAbiertos "Recarga conjuntos de datos" "HTTPS / GeoJSON"
        contexto -> openWeather "Pide el tiempo actual" "HTTPS / JSON"
        contexto -> redis "Guarda y lee el tiempo de cada celda" "RESP"

        mobile -> gateway "HTTPS / JSON"
        web -> gateway "HTTPS / JSON"
        gateway -> api "HTTPS / JSON"
        api -> db "JDBC"
        api -> rabbitmq "Publica eventos desde el outbox" "AMQP"
        api -> redis "Guarda y lee los indicadores del dashboard" "RESP"
        gateway -> contexto "HTTPS / JSON"
        contexto -> dbContexto "JDBC"
        gateway -> audit "HTTPS / JSON"
        audit -> dbAudit "JDBC"
        audit -> rabbitmq "Consume todos los eventos" "AMQP"
        contexto -> rabbitmq "Consume los eventos que crean incidencias" "AMQP"
        prometheus -> rabbitmq "Scrape de métricas cada 15 s"
        alloy -> rabbitmq "Lee los logs por el socket de Docker"
        alloy -> redis "Lee los logs por el socket de Docker"
        api -> cloudinary "Sube y borra fotografías" "HTTPS"
        mobile -> cloudinary "Descarga fotografías con URL firmada" "HTTPS"
        web -> cloudinary "Descarga fotografías con URL firmada" "HTTPS"
        prometheus -> api "Scrape de métricas cada 15 s"
        prometheus -> contexto "Scrape de métricas cada 15 s"
        prometheus -> audit "Scrape de métricas cada 15 s"
        alloy -> api "Lee los logs por el socket de Docker"
        alloy -> contexto "Lee los logs por el socket de Docker"
        alloy -> audit "Lee los logs por el socket de Docker"
        alloy -> gateway "Lee los logs por el socket de Docker"
        alloy -> db "Lee los logs por el socket de Docker"
        alloy -> loki "Envía los logs"
        grafana -> prometheus "PromQL"
        grafana -> loki "LogQL"
    }

    views {
        systemContext sistema "Contexto" {
            include *
            autolayout lr
        }

        container sistema "Contenedores" {
            include *
            autolayout tb
        }

        styles {
            element "Person" {
                shape person
                background #0b4884
                color #ffffff
                stroke #073763
                strokeWidth 3
            }
            element "Software System" {
                background #d0e6fb
                color #1a1a1a
                stroke #2f7ed8
                strokeWidth 3
            }
            element "Container" {
                background #d0e6fb
                color #1a1a1a
                stroke #2f7ed8
                strokeWidth 3
            }
            element "Database" {
                background #d9f7d9
                color #1a1a1a
                stroke #3cb043
                strokeWidth 3
            }
            element "Externo" {
                background #d9f7d9
                color #1a1a1a
                stroke #3cb043
                strokeWidth 3
            }
            relationship "Relationship" {
                dashed true
                thickness 2
                color #555555
            }
        }
    }
}
