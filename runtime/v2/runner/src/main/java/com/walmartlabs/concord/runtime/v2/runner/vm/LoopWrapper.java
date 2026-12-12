package com.walmartlabs.concord.runtime.v2.runner.vm;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2023 Walmart Inc.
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

import com.walmartlabs.concord.runtime.v2.model.Loop;
import com.walmartlabs.concord.runtime.v2.model.Step;
import com.walmartlabs.concord.runtime.v2.runner.compiler.CompilerContext;
import com.walmartlabs.concord.runtime.v2.runner.context.ContextFactory;
import com.walmartlabs.concord.runtime.v2.sdk.Context;
import com.walmartlabs.concord.runtime.v2.sdk.EvalContext;
import com.walmartlabs.concord.runtime.v2.sdk.EvalContextFactory;
import com.walmartlabs.concord.runtime.v2.sdk.ExpressionEvaluator;
import com.walmartlabs.concord.svm.Runtime;
import com.walmartlabs.concord.svm.*;

import java.io.Serializable;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public abstract class LoopWrapper implements Command {

    public static LoopWrapper of(CompilerContext ctx, Command cmd, Loop withItems,
                                 Collection<String> outVariables,
                                 Map<String, Serializable> outMapping,
                                 String outExpression,
                                 Step step) {
        return of(ctx, cmd, withItems, outVariables, outMapping, outExpression, step, null);
    }

    /**
     * @param iteration creates each iteration command, {@code null} to reuse the original command
     */
    public static LoopWrapper of(CompilerContext ctx, Command cmd, Loop withItems,
                                 Collection<String> outVariables,
                                 Map<String, Serializable> outMapping,
                                 String outExpression,
                                 Step step,
                                 LoopIterationCommand.Factory iteration) {
        Collection<String> out = Collections.emptyList();
        if (outMapping != null && !outMapping.isEmpty()) {
            // serializable
            out = new HashSet<>(outMapping.keySet());
        } else if (!outVariables.isEmpty()) {
            out = outVariables;
        }

        Loop.Mode mode = withItems.mode();
        switch (mode) {
            case SERIAL:
                return new SerialWithItems(cmd, withItems, out, outExpression, step, iteration);
            case PARALLEL:
                return new ParallelWithItems(ctx, cmd, withItems, out, outExpression, step, iteration);
            default:
                throw new IllegalArgumentException("Unknown withItems mode: " + mode);
        }
    }

    private static final long serialVersionUID = 1L;

    // TODO move into the actual Constants
    public static final String CURRENT_ITEMS = "items";
    public static final String CURRENT_INDEX = "itemIndex";
    public static final String CURRENT_ITEM = "item";

    protected final Command cmd;
    protected final Serializable items;
    private final Collection<String> outVariables;
    protected final String outExpression;
    private final Step step;

    /**
     * {@code null} if no iteration factory was supplied or in processes started by older runners.
     */
    protected final LoopIterationCommand.Factory iteration;

    protected LoopWrapper(Command cmd, Serializable items, Collection<String> outVariables, String outExpression, Step step,
                          LoopIterationCommand.Factory iteration) {
        this.cmd = cmd;
        this.items = items;
        this.outVariables = outVariables;
        this.outExpression = outExpression;
        this.step = step;
        this.iteration = iteration;
    }

    public Step getStep() {
        return step;
    }

    @Override
    public void eval(Runtime runtime, State state, ThreadId threadId) {
        try {
            execute(runtime, state, threadId);
        } catch (Exception e) {
            LogSegmentUtils.withLogContext(runtime, state, threadId, () -> StepCommand.logException(step, state, threadId, e));
            throw e;
        }
    }

    private void execute(Runtime runtime, State state, ThreadId threadId) {
        Frame frame = state.peekFrame(threadId);
        frame.pop();

        // create the context explicitly
        ContextFactory contextFactory = runtime.getService(ContextFactory.class);
        Context ctx = contextFactory.create(runtime, state, threadId, getCurrentStep());

        Serializable value = items;
        if (value == null) {
            // value is null, not going to run the wrapped command at all
            initOutVariables(state, threadId, getEffectiveOutVariables(runtime, ctx));
            return;
        }

        EvalContextFactory ecf = runtime.getService(EvalContextFactory.class);
        ExpressionEvaluator ee = runtime.getService(ExpressionEvaluator.class);
        value = ee.eval(ecf.global(ctx), value, Serializable.class);

        // prepare items
        // store items in an ArrayList because it is Serializable
        ArrayList<Serializable> items = LoopItemSanitizer.sanitize(value);
        Collection<String> effectiveOutVariables = getEffectiveOutVariables(runtime, ctx);
        if (items == null || items.isEmpty()) {
            initOutVariables(state, threadId, effectiveOutVariables);
            return;
        }

        eval(runtime, state, threadId, ctx, items, effectiveOutVariables);
    }

    private Collection<String> getEffectiveOutVariables(Runtime runtime, Context ctx) {
        Collection<String> effectiveOutVariables = outVariables;
        if (outExpression != null) {
            EvalContextFactory ecf = runtime.getService(EvalContextFactory.class);
            ExpressionEvaluator ee = runtime.getService(ExpressionEvaluator.class);
            Object outExpr = ee.eval(ecf.global(ctx), outExpression, Object.class);
            if (outExpr instanceof List<?> l) {
                effectiveOutVariables = l.stream().filter(Objects::nonNull).map(Object::toString).toList();
            } else if (outExpr instanceof Map<?, ?> m) {
                effectiveOutVariables = m.keySet().stream().filter(Objects::nonNull).map(Object::toString).toList();
            }
        }
        return effectiveOutVariables;
    }

    private static void initOutVariables(State state, ThreadId threadId, Collection<String> outVars) {
        if (outVars == null || outVars.isEmpty()) {
            return;
        }

        Frame targetFrame = VMUtils.assertNearestRoot(state, threadId);
        for (String var : outVars) {
            VMUtils.putLocal(targetFrame, var, new ArrayList<>());
        }
    }

    protected abstract void eval(Runtime runtime, State state, ThreadId threadId, Context ctx, ArrayList<Serializable> items, Collection<String> outVariables);

    private Step getCurrentStep() {
        if (cmd instanceof StepCommand) {
            return ((StepCommand<?>) cmd).getStep();
        }
        return null;
    }

    static class ParallelWithItems extends LoopWrapper {

        private static final long serialVersionUID = 1L;

        private final Parallelism parallelism;

        protected ParallelWithItems(CompilerContext ctx, Command cmd, Loop loop, Collection<String> outVariables, String outExpression, Step step,
                                    LoopIterationCommand.Factory iteration) {
            super(cmd, loop.items(), outVariables, outExpression, step, iteration);

            this.parallelism = processParallelism(ctx, loop);
        }

        private static Parallelism processParallelism(CompilerContext ctx, Loop loop) {
            int defaultParallelism = ctx.processDefinition().configuration().parallelLoopParallelism();

            Object parallelism = loop.options().get("parallelism");
            if (parallelism == null) {
                return new Parallelism(null, defaultParallelism);
            } else if (parallelism instanceof String) {
                return new Parallelism((String) parallelism, defaultParallelism);
            } else if (parallelism instanceof Number) {
                return new Parallelism(null, ((Number) parallelism).intValue());
            }

            throw new RuntimeException("Unknown loop parallelism value type: " + parallelism.getClass());
        }

        @Override
        protected void eval(Runtime runtime, State state, ThreadId threadId, Context ctx, ArrayList<Serializable> items, Collection<String> outVariables) {
            // target frame for out variables
            Frame targetFrame = VMUtils.assertNearestRoot(state, threadId);

            Map<String, List<Serializable>> outVarsAccumulator = new ConcurrentHashMap<>();
            state.pushFrame(threadId, Frame.builder()
                    .commands(new SetVariablesCommand(outVarsAccumulator, targetFrame),
                            new ParallelLoopCommand(cmd, getStep(), items, toBatchSize(runtime, ctx, parallelism), outVariables, outVarsAccumulator, iteration))
                    .nonRoot()
                    .build());
        }

        private static int toBatchSize(Runtime runtime, Context ctx, Parallelism parallelism) {
            if (parallelism.getExpression() == null) {
                return parallelism.getValue();
            }

            EvalContextFactory ecf = runtime.getService(EvalContextFactory.class);
            EvalContext evalContext = ecf.global(ctx);

            ExpressionEvaluator ee = runtime.getService(ExpressionEvaluator.class);
            Number result = ee.eval(evalContext, parallelism.getExpression(), Number.class);
            if (result == null) {
                return parallelism.getValue();
            }
            return result.intValue();
        }
    }

    static class ParallelLoopCommand extends StepCommand<Step> {

        private static final long serialVersionUID = 1L;
        private static final long BUSY_WAIT_SLEEP = 100;

        private final Command cmd;
        private final ArrayList<Serializable> items;
        private final int parallelism;
        private final Collection<String> outVariables;
        private final Map<String, List<Serializable>> outVarsAccumulator;
        private final LoopIterationCommand.Factory iteration;
        private final Set<ThreadId> active = new LinkedHashSet<>();
        private final Set<ThreadId> failed = new LinkedHashSet<>();

        private int nextItemIndex;

        private ParallelLoopCommand(Command cmd,
                                    Step step,
                                    ArrayList<Serializable> items,
                                    int parallelism,
                                    Collection<String> outVariables,
                                    Map<String, List<Serializable>> outVarsAccumulator,
                                    LoopIterationCommand.Factory iteration) {
            super(step);
            this.cmd = cmd;
            this.items = items;
            this.parallelism = parallelism;
            if (parallelism <= 0) {
                throw new IllegalArgumentException("Loop parallelism must be greater than zero: " + parallelism);
            }
            this.outVariables = outVariables;
            this.outVarsAccumulator = outVarsAccumulator;
            this.iteration = iteration;
        }

        @Override
        protected void execute(Runtime runtime, State state, ThreadId threadId) {
            Frame frame = state.peekFrame(threadId);

            while (true) {
                Map<ThreadId, ThreadStatus> statuses = state.threadStatus();
                boolean hasRunning = updateActiveThreads(statuses);
                if (!failed.isEmpty()) {
                    if (hasRunning) {
                        sleep();
                        continue;
                    }

                    throw new ParallelExecutionException(failed.stream()
                            .sorted()
                            .map(state::clearThreadError)
                            .filter(Objects::nonNull)
                            .toList());
                }

                boolean scheduled = false;
                while (active.size() < parallelism && nextItemIndex < items.size()) {
                    scheduleFork(state, threadId, nextItemIndex++);
                    scheduled = true;
                }
                if (scheduled) {
                    return;
                }

                if (active.isEmpty() && nextItemIndex >= items.size()) {
                    frame.pop();
                    return;
                }

                statuses = state.threadStatus();
                if (allActiveThreadsSuspended(statuses)) {
                    state.setStatus(threadId, ThreadStatus.SUSPENDED);
                    return;
                }

                sleep();
            }
        }

        private boolean updateActiveThreads(Map<ThreadId, ThreadStatus> statuses) {
            boolean hasRunning = false;
            Iterator<ThreadId> i = active.iterator();
            while (i.hasNext()) {
                ThreadId id = i.next();
                ThreadStatus status = statuses.getOrDefault(id, ThreadStatus.DONE);
                hasRunning |= switch (status) {
                    case DONE -> {
                        i.remove();
                        yield false;
                    }
                    case FAILED -> {
                        failed.add(id);
                        i.remove();
                        yield false;
                    }
                    case READY, UNWINDING -> true;
                    case SUSPENDED -> false;
                };
            }

            return hasRunning;
        }

        private void scheduleFork(State state, ThreadId threadId, int index) {
            ThreadId childThreadId = state.nextThreadId();

            Frame cmdFrame = Frame.builder()
                    .nonRoot()
                    .build();
            cmdFrame.setLocal(CURRENT_ITEMS, items);
            cmdFrame.setLocal(CURRENT_INDEX, index);
            cmdFrame.setLocal(CURRENT_ITEM, items.get(index));
            cmdFrame.push(new ForkCommand(childThreadId, new CollectVariablesCommand(outVariables, null, outVarsAccumulator), LoopIterationCommand.of(index, cmd, iteration)));

            active.add(childThreadId);
            state.pushFrame(threadId, cmdFrame);
        }

        private boolean allActiveThreadsSuspended(Map<ThreadId, ThreadStatus> statuses) {
            if (active.isEmpty()) {
                return false;
            }

            for (ThreadId id : active) {
                if (statuses.get(id) != ThreadStatus.SUSPENDED) {
                    return false;
                }
            }

            return true;
        }

        private static void sleep() {
            try {
                Thread.sleep(BUSY_WAIT_SLEEP);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Parallel loop interrupted", e);
            }
        }
    }

    /**
     * Wraps a command into a loop specified by {@code withItems} option.
     * Creates a new call frame and keeps the item list, the current item
     * and the index as frame-local variables.
     */
    static class SerialWithItems extends LoopWrapper {

        private static final long serialVersionUID = 1L;

        protected SerialWithItems(Command cmd, Loop loop, Collection<String> outVariables, String outVariablesExpression, Step step,
                                  LoopIterationCommand.Factory iteration) {
            super(cmd, loop.items(), outVariables, outVariablesExpression, step, iteration);
        }

        @Override
        protected void eval(Runtime runtime, State state, ThreadId threadId, Context ctx, ArrayList<Serializable> items, Collection<String> outVariables) {
            Frame loop = Frame.builder()
                    .nonRoot()
                    .build();

            loop.setLocal(CURRENT_ITEMS, items);
            loop.setLocal(CURRENT_INDEX, 0);
            loop.setLocal(CURRENT_ITEM, items.get(0));

            Map<String, List<Serializable>> variablesAccumulator = new ConcurrentHashMap<>();

            Frame targetFrame = VMUtils.assertNearestRoot(state, threadId);
            loop.push(new SetVariablesCommand(variablesAccumulator, targetFrame));

            loop.push(new WithItemsNext(outVariables, variablesAccumulator, cmd, iteration)); // next iteration

            Frame cmdFrame = Frame.builder()
                    .commands(LoopIterationCommand.of(0, cmd, iteration))
                    .root()
                    .build();

            loop.push(new CollectVariablesCommand(outVariables, cmdFrame, variablesAccumulator));

            state.pushFrame(threadId, loop);
            state.pushFrame(threadId, cmdFrame);
        }
    }

    static class WithItemsNext implements Command {

        private static final long serialVersionUID = 1L;

        private final Collection<String> outVariables;
        private final Map<String, List<Serializable>> variablesAccumulator;
        private final Command cmd;
        private final LoopIterationCommand.Factory iteration;

        public WithItemsNext(Collection<String> outVariables, Map<String, List<Serializable>> variablesAccumulator, Command cmd) {
            this(outVariables, variablesAccumulator, cmd, null);
        }

        public WithItemsNext(Collection<String> outVariables, Map<String, List<Serializable>> variablesAccumulator, Command cmd,
                             LoopIterationCommand.Factory iteration) {
            this.outVariables = outVariables;
            this.variablesAccumulator = variablesAccumulator;
            this.cmd = cmd;
            this.iteration = iteration;
        }

        @Override
        public void eval(Runtime runtime, State state, ThreadId threadId) {
            Frame loop = state.peekFrame(threadId);
            loop.pop();

            List<Serializable> items = VMUtils.assertLocal(state, threadId, CURRENT_ITEMS);

            int index = VMUtils.assertLocal(state, threadId, CURRENT_INDEX);
            if (index + 1 >= items.size()) {
                // end of the line, do nothing
                return;
            }

            int newIndex = index + 1;
            loop.setLocal(CURRENT_INDEX, newIndex);
            loop.setLocal(CURRENT_ITEM, items.get(newIndex));

            loop.push(new WithItemsNext(outVariables, variablesAccumulator, cmd, iteration)); // next iteration

            // frame wrapped command
            Frame cmdFrame = Frame.builder()
                    .commands(LoopIterationCommand.of(newIndex, cmd, iteration))
                    .root()
                    .build();

            loop.push(new CollectVariablesCommand(outVariables, cmdFrame, variablesAccumulator));

            state.pushFrame(threadId, cmdFrame);
        }
    }

    static class SetVariablesCommand implements Command {

        private static final long serialVersionUID = 1L;

        private final Map<String, List<Serializable>> variables;
        private final Frame targetFrame;

        private SetVariablesCommand(Map<String, List<Serializable>> variables, Frame targetFrame) {
            this.variables = variables;
            this.targetFrame = targetFrame;
        }

        @Override
        public void eval(Runtime runtime, State state, ThreadId threadId) throws Exception {
            Frame frame = state.peekFrame(threadId);
            frame.pop();

            if (variables.isEmpty()) {
                return;
            }

            for (Map.Entry<String, List<Serializable>> e : variables.entrySet()) {
                VMUtils.putLocal(targetFrame, e.getKey(), e.getValue());
            }
        }
    }

    /**
     * Collect values of the specified variables from the source frame or nearest root frame into
     * internal accumulator.
     */
    // TODO: BRIG: step command, with handle error?
    static class CollectVariablesCommand implements Command {

        private static final long serialVersionUID = 1L;

        private final Collection<String> variables;
        private final Map<String, List<Serializable>> variablesAccumulator;

        private final Frame sourceFrame;

        public CollectVariablesCommand(Collection<String> variables, Frame sourceFrame, Map<String, List<Serializable>> variablesAccumulator) {
            this.variables = variables;
            this.sourceFrame = sourceFrame;
            this.variablesAccumulator = variablesAccumulator;
        }

        @Override
        public void eval(Runtime runtime, State state, ThreadId threadId) throws Exception {
            Frame frame = state.peekFrame(threadId);
            frame.pop();

            if (variables.isEmpty()) {
                return;
            }

            Frame effectiveSourceFrame = sourceFrame != null ? sourceFrame : VMUtils.assertNearestRoot(state, threadId);

            for (String var : variables) {
                Serializable result = effectiveSourceFrame.hasLocal(var) ? effectiveSourceFrame.getLocal(var) : null;

                variablesAccumulator.compute(var, (k, v) -> {
                    List<Serializable> values = v;
                    if (values == null) {
                        values = new ArrayList<>();
                    }
                    values.add(result);
                    return values;
                });
            }
        }
    }

    private static class Parallelism implements Serializable {

        private static final long serialVersionUID = 1L;

        private final String expression;
        private final int value;

        public Parallelism(String expression, int value) {
            this.expression = expression;
            this.value = value;
        }

        public String getExpression() {
            return expression;
        }

        public int getValue() {
            return value;
        }
    }
}
