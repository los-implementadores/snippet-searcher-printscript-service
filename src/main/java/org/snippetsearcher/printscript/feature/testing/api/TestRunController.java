package org.snippetsearcher.printscript.feature.testing.api;

import jakarta.validation.Valid;
import org.snippetsearcher.printscript.feature.testing.TestRunner;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Runs one test case of a snippet (US 8). The snippets service owns the tests; this endpoint only
 * runs them and does not store anything.
 *
 * <p>A test that fails is not an error of the request: it answers 200 with {@code "fail"}. A
 * malformed request (no {@code content}, an unknown version) answers 400.
 */
@RestController
public class TestRunController {

  private final TestRunner runner;

  public TestRunController(TestRunner runner) {
    this.runner = runner;
  }

  @PostMapping("/tests/run")
  public TestRunResponse run(@Valid @RequestBody TestRunRequest request) {
    return runner.run(request);
  }
}
