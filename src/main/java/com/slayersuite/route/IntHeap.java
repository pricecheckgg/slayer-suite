package com.slayersuite.route;

import java.util.Arrays;

/** A binary heap of (key, value) ints, smallest key first. */
final class IntHeap
{
	private int[] keys;
	private int[] vals;
	private int size;

	IntHeap(int capacity)
	{
		keys = new int[capacity];
		vals = new int[capacity];
	}

	boolean isEmpty()
	{
		return size == 0;
	}

	int peekKey()
	{
		return keys[0];
	}

	/** Empties the heap and keeps its arrays for the next search. */
	void clear()
	{
		size = 0;
	}

	/** Entries the arrays hold without growing. */
	int capacity()
	{
		return keys.length;
	}

	void push(int key, int val)
	{
		if (size == keys.length)
		{
			// both or neither: a heap half grown would be broken for whoever uses it next
			int[] k = Arrays.copyOf(keys, size * 2);
			int[] v = Arrays.copyOf(vals, size * 2);
			keys = k;
			vals = v;
		}
		int i = size++;
		while (i > 0)
		{
			int p = (i - 1) >>> 1;
			if (keys[p] <= key)
			{
				break;
			}
			keys[i] = keys[p];
			vals[i] = vals[p];
			i = p;
		}
		keys[i] = key;
		vals[i] = val;
	}

	int pop()
	{
		int out = vals[0];
		int key = keys[--size];
		int val = vals[size];
		int i = 0;
		while (true)
		{
			int l = 2 * i + 1;
			if (l >= size)
			{
				break;
			}
			int r = l + 1;
			int c = r < size && keys[r] < keys[l] ? r : l;
			if (keys[c] >= key)
			{
				break;
			}
			keys[i] = keys[c];
			vals[i] = vals[c];
			i = c;
		}
		if (size > 0)
		{
			keys[i] = key;
			vals[i] = val;
		}
		return out;
	}
}
