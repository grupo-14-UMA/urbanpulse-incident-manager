INSERT INTO dataset (name, url, source, license, refresh_every_days, name_property, type_property, default_type)
VALUES
	('Contenedores de ropa usada',
	 'https://datosabiertos.malaga.eu/recursos/ambiente/contenedores/da_medioAmbiente_contenedoresRopa-4326.geojson',
	 'Datos abiertos del Ayuntamiento de Málaga', 'CC BY-SA 4.0', 14, 'NOMBRE', NULL, 'Contenedor de ropa usada'),
	('Contenedores de aceite usado',
	 'https://datosabiertos.malaga.eu/recursos/ambiente/contenedores/da_medioAmbiente_contenedoresAceite-4326.geojson',
	 'Datos abiertos del Ayuntamiento de Málaga', 'CC BY-SA 4.0', 14, 'NOMBRE', NULL, 'Contenedor de aceite usado'),
	-- NOMBRE is an internal code here (AFECTACION_0000576_313322); DESCRIPCION says what happens.
	('Cortes de tráfico',
	 'https://datosabiertos.malaga.eu/recursos/transporte/trafico/da_cortesTrafico-4326.geojson',
	 'Datos abiertos del Ayuntamiento de Málaga', 'CC BY-SA 4.0', 1, 'DESCRIPCION', 'TIPOAFECTACION', 'Afección al tráfico');
