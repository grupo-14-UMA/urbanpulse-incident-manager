package es.uma.urbanpulse.context.dataset;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/context/datasets")
@Tag(name = "Conjuntos de datos abiertos")
class DatasetController {

	private final DatasetService datasets;

	DatasetController(DatasetService datasets) {
		this.datasets = datasets;
	}

	@GetMapping
	@Operation(summary = "Lista los conjuntos configurados y su última recarga",
			description = "Solo para Operador y Administrador.")
	List<DatasetResponse> list() {
		return this.datasets.list();
	}

}
