package com.oop.backend.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.ortools.Loader;
import com.google.ortools.linearsolver.MPConstraint;
import com.google.ortools.linearsolver.MPObjective;
import com.google.ortools.linearsolver.MPSolver;
import com.google.ortools.linearsolver.MPVariable;
import org.junit.jupiter.api.Test;

/** Proves the OR-Tools native library loads on this machine and the MIP backend solves. No database needed. */
class OrToolsSmokeTest {

    @Test
    void solvesTinyMip() {
        Loader.loadNativeLibraries();
        MPSolver solver = MPSolver.createSolver("SCIP");
        assertNotNull(solver, "SCIP backend not available");

        // max x + 2y  s.t.  x + y <= 3.5,  x, y integer in [0, 2]  ->  x = 1, y = 2, objective 5
        MPVariable x = solver.makeIntVar(0, 2, "x");
        MPVariable y = solver.makeIntVar(0, 2, "y");
        MPConstraint c = solver.makeConstraint(Double.NEGATIVE_INFINITY, 3.5, "cap");
        c.setCoefficient(x, 1);
        c.setCoefficient(y, 1);
        MPObjective objective = solver.objective();
        objective.setCoefficient(x, 1);
        objective.setCoefficient(y, 2);
        objective.setMaximization();

        assertEquals(MPSolver.ResultStatus.OPTIMAL, solver.solve());
        assertEquals(5.0, objective.value(), 1e-9);
    }
}
