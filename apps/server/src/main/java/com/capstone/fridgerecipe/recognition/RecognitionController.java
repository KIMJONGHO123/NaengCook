package com.capstone.fridgerecipe.recognition;

import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.capstone.fridgerecipe.recognition.RecognitionService.RecognizedItem;

@RestController
@RequestMapping("/api/ingredients")
public class RecognitionController {

	private final RecognitionService service;

	public RecognitionController(RecognitionService service) {
		this.service = service;
	}

	@PostMapping(path = "/recognize", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public Map<String, List<RecognizedItem>> recognize(@RequestParam MultipartFile image,
		@RequestParam String type) {
		return Map.of("items", service.recognize(image, type));
	}
}
