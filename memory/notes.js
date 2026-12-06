'use strict';

const { readMemory, addNote } = require('./store');

function createNote(text, projectId = null) {
  return addNote(text, projectId);
}

function getNotes(projectId = null) {
  const memory = readMemory();

  if (!projectId) {
    return memory.notes;
  }

  return memory.notes.filter(
    note => note.projectId === projectId
  );
}

function searchNotes(query) {
  if (typeof query !== 'string' || !query.trim()) {
    return [];
  }

  const memory = readMemory();
  const search = query.trim().toLowerCase();

  return memory.notes.filter(note =>
    note.text.toLowerCase().includes(search)
  );
}

module.exports = {
  createNote,
  getNotes,
  searchNotes
};
