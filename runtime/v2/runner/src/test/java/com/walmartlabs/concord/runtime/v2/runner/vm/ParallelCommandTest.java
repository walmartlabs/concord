package com.walmartlabs.concord.runtime.v2.runner.vm;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2026 Walmart Inc.
 * -----
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * =====
 */

import com.walmartlabs.concord.runtime.v2.model.ParallelBlock;
import com.walmartlabs.concord.runtime.v2.model.ParallelBlockOptions;
import com.walmartlabs.concord.runtime.v2.sdk.Context;
import com.walmartlabs.concord.runtime.v2.sdk.EvalContext;
import com.walmartlabs.concord.runtime.v2.sdk.EvalContextFactory;
import com.walmartlabs.concord.runtime.v2.sdk.ExpressionEvaluator;
import com.walmartlabs.concord.svm.Command;
import com.walmartlabs.concord.svm.Frame;
import com.walmartlabs.concord.svm.InMemoryState;
import com.walmartlabs.concord.svm.Runtime;
import com.walmartlabs.concord.svm.ThreadId;
import com.walmartlabs.concord.svm.ThreadStatus;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ParallelCommandTest {

    @Test
    public void testMappedOutputWithNullLocal() throws Exception {
        var frame = Frame.builder().root().build();
        var state = new InMemoryState(frame);
        var parent = state.getRootThreadId();
        var runtime = mock(Runtime.class);
        var context = mock(Context.class);
        var evalContext = mock(EvalContext.class);
        var contextFactory = mock(EvalContextFactory.class);
        var evaluator = mock(ExpressionEvaluator.class);
        when(runtime.getService(Context.class)).thenReturn(context);
        when(runtime.getService(EvalContextFactory.class)).thenReturn(contextFactory);
        when(runtime.getService(ExpressionEvaluator.class)).thenReturn(evaluator);
        when(contextFactory.global(eq(context), anyMap())).thenAnswer(invocation -> {
            var locals = invocation.<Map<String, Object>>getArgument(1);
            assertEquals("ok", locals.get("result"));
            assertTrue(locals.containsKey("optional"));
            assertNull(locals.get("optional"));
            return evalContext;
        });

        var options = ParallelBlockOptions.builder().outExpr(Map.of("output", "${result}")).build();
        when(evaluator.evalAsMap(evalContext, options.outExpr())).thenReturn(Map.of("output", "ok"));

        doAnswer(invocation -> {
            var child = invocation.<ThreadId>getArgument(1);
            var childFrame = state.peekFrame(child);
            while (childFrame.peek() != null) {
                childFrame.peek().eval(runtime, state, child);
            }
            state.setStatus(child, ThreadStatus.DONE);
            return null;
        }).when(runtime).spawn(eq(state), any());

        Command branch = (r, s, t) -> {
            var childFrame = s.peekFrame(t);
            childFrame.pop();
            childFrame.setLocal("optional", null);
            childFrame.setLocal("result", "ok");
        };
        var step = new ParallelBlock(null, List.of(), options);
        var parallel = new ParallelCommand(step, List.of(branch));
        frame.push(parallel);

        parallel.execute(runtime, state, parent);
        frame.peek().eval(runtime, state, parent);
        ((JoinCommand<?>) frame.peek()).execute(runtime, state, parent);
        ((ParallelCommand.EvalVariablesCommand) frame.peek()).execute(runtime, state, parent);

        assertEquals("ok", frame.getLocal("output"));
    }
}
